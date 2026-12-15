"""Bounded export checks and expected shader inventories; no graphics driver required."""
import hashlib
import json
import os
import re
import struct
import tempfile
from pathlib import Path

import dmsv


MODELS = (0, 4, 3, 1, 2, 5)  # NVN stage -> SPIR-V execution model


def validate_spirv(data, stage):
    # Bounded decoding adapted from dm/android/tools/spv_module.py in
    # thehobbit85/nxnative at 1f01e28c87da (MIT, see nxnative/LICENSE).
    if stage not in range(6) or len(data) < 20 or len(data) % 4:
        raise ValueError('invalid shader stage or truncated SPIR-V')
    w = struct.unpack(f'<{len(data) // 4}I', data)
    if w[0] != 0x07230203 or w[1] not in (0x10000, 0x10100, 0x10200, 0x10300) or not w[3] or w[4]:
        raise ValueError('invalid SPIR-V header for Vulkan 1.1')
    at = 5; models = []
    while at < len(w):
        n, op = w[at] >> 16, w[at] & 0xffff
        if not n or at + n > len(w): raise ValueError(f'invalid SPIR-V instruction at word {at}')
        if op == 15:
            if n < 4: raise ValueError('truncated SPIR-V entry point')
            models.append(w[at + 1])
        at += n
    if models != [MODELS[stage]]: raise ValueError('SPIR-V entry point does not match shader stage')


def check_batch(result, count):
    # dmsh_xlate returns 1 for a completed batch containing unsupported shaders.
    # Its final summary distinguishes that result from a crash or truncated run.
    lines = result.stdout.rstrip().splitlines()
    summary = re.fullmatch(r'translated: (\d+) ok, (\d+) failed', lines[-1]) if lines else None
    if summary:
        ok, bad = map(int, summary.groups())
        if ok + bad == count and result.returncode == bool(bad):
            return
    # The return code is the diagnosis the old message threw away (Ori, 2026-12-13: 3,931 shaders with
    # 'did not complete its batch: ' and an empty stderr -- a process the system killed, -9, leaves no
    # stderr at all, and without the code nobody could tell a kill from a crash). Name it, and keep the
    # last stdout line too: a summary that does not add up is a different failure from no summary.
    tail = (result.stdout or '').rstrip().splitlines()
    raise RuntimeError(f'shader translator did not complete its batch (exit {result.returncode}'
                       f'{", last line: " + tail[-1] if tail else ""}): ' + (result.stderr or '')[-2000:])


def validate_resource(resource, key, stage):
    if not isinstance(resource, dict) or resource.get('key') != key or resource.get('stage') != ('vs','ps','gs','hs','ds','cs')[stage]:
        raise ValueError(f'{key}: translator reflection identity mismatch')
    fields = dict(cbufs=('binding','slot'), sbufs=('binding','slot','cb_slot','cb_offset','flags'),
                  textures=('binding','type','cbuf_slot','handle','array','flags'),
                  images=('binding','type','cbuf_slot','handle','array','flags'))
    for name, integers in fields.items():
        rows = resource.get(name)
        if not isinstance(rows, list): raise ValueError(f'{key}: missing reflection {name}')
        bindings = set()
        for row in rows:
            if not isinstance(row, dict) or any(type(row.get(f)) is not int for f in integers):
                raise ValueError(f'{key}: invalid reflection {name} row')
            if row['binding'] < 0 or row['binding'] in bindings: raise ValueError(f'{key}: invalid reflection binding')
            bindings.add(row['binding'])
            if name in ('textures','images') and (not isinstance(row.get('format'), str) or type(row.get('separate')) is not bool):
                raise ValueError(f'{key}: invalid image reflection')
    if 'fetch1d' in resource and (not isinstance(resource['fetch1d'], list) or any(type(x) is not int for x in resource['fetch1d'])):
        raise ValueError(f'{key}: invalid fetch1d reflection')


def validate_bindings(bindings, resource):
    # classify() uses the ordered SBuffer rows to recover guest addresses and writes.
    sbufs = sorted(resource['sbufs'], key=lambda x: x['binding'])
    for binding in bindings:
        match = re.fullmatch(r'[a-z]+_s(\d+)', binding['name'])
        if match:
            index = int(match.group(1))
            if index >= len(sbufs) or sbufs[index]['binding'] != binding['binding']:
                raise ValueError('storage buffer reflection does not match SPIR-V')


def output(directory, key, stage, stem=None):
    # stem: the files' name when it is not the key (a checkpoint entry, <key>.<job hash>); the reflection
    # must still name the key itself
    stem = key if stem is None else stem
    spv, reflection = Path(directory) / f'{stem}.spv', Path(directory) / f'{stem}.res.json'
    if not spv.is_file(): return None
    data = spv.read_bytes(); validate_spirv(data, stage)
    if not reflection.is_file(): raise ValueError(f'{key}: translator omitted reflection')
    resource = json.loads(reflection.read_text(encoding='utf-8'))
    validate_resource(resource, key, stage)
    return data, resource


def check_bundle(path, report):
    """Validate the emitted inventory against the exporter's complete expected list."""
    if not isinstance(report, dict) or report.get('schema') != 1: raise ValueError('invalid shader export report')
    expected, failed = {}, set()
    for row in report.get('expected', []):
        if (not isinstance(row, list) or len(row) != 2 or not isinstance(row[0], str) or len(row[0]) != 16 or
                row[1] not in range(6)):
            raise ValueError('invalid expected shader')
        key = int(row[0], 16)
        if key in expected: raise ValueError('duplicate expected shader')
        expected[key] = row[1]
    for row in report.get('failed', []):
        if not isinstance(row, list) or len(row) != 2 or not isinstance(row[1], str): raise ValueError('invalid failed shader')
        key = int(row[0], 16)
        if key not in expected or key in failed: raise ValueError('unexpected failed shader')
        failed.add(key)
    emitted = {}
    with dmsv.Bundle(str(path)) as bundle:
        for e in bundle.entries:
            key, stage = e[:2]
            if key in emitted or expected.get(key) != stage or key in failed: raise ValueError('unexpected shader bundle entry')
            emitted[key] = stage
    if set(emitted) | failed != set(expected): raise ValueError('shader export inventory is incomplete')
    if not expected: raise ValueError('shader export inventory is empty: no shader was expected or translated')
    return len(emitted), len(expected), not failed


# One translation process's batch, in shaders. Bounded, never a share of the whole set: the old split gave each
# worker selected[i::jobs] -- thousands of shaders in one .NET run for a game like Ori (52,638) -- so a worker's
# memory grew with the game, progress only moved when a whole share ended (the ~50% the player saw), and a system
# kill (the phone restarting its screen) lost every shader translated so far. 256 keeps one process's work small
# next to the 600 MB/worker budget porter/memory.py plans with, makes progress move per batch, and bounds what a
# kill can lose to the batches in flight; the extra .NET starts (a few hundred for the largest games, jobs at a
# time) cost far less than retranslating. No extra worker cap for huge counts: with the batch bounded, a worker's
# memory no longer follows the count, so memory.jobs' free-memory cap is the right and only one.
BATCH_SHADERS = 256


def batches(selected, size=BATCH_SHADERS):
    """The selected shader keys in bounded batches, in order: at most `size` per translation process,
    however many shaders the game has. Concurrency is the caller's --jobs, not the batch count"""
    if size < 1: raise ValueError(f'batch size must be positive: {size}')
    return [selected[i:i + size] for i in range(0, len(selected), size)]


# The batch a worker runs, by the memory the device has free per worker (porter/memory.py plans the
# workers; shader_vk.py --batch carries this number). Bigger batches amortise the .NET start and the
# checkpoint bookkeeping over more shaders; smaller ones bound what a killed process loses and what
# it holds. 256 is the proven middle (Ori: 206 batches, 4 workers, 2,347 s); with room to spare a
# worker takes 512 (half the starts), and when memory is tight it takes 128 so more workers fit
# beside each other instead of one fat batch at a time. Never above 512: the old unbounded split
# (thousands per process) is what got the build killed at ~50% in the first place.
MAX_BATCH_SHADERS = 512
MIN_BATCH_SHADERS = 64


def batch_size(avail_mb, workers):
    """The shaders per translation process for `workers` processes sharing `avail_mb` free MB
    (None: unknown, a desktop -- the proven 256). Bounded [MIN, MAX] whatever the memory says"""
    if avail_mb is None or workers < 1: return BATCH_SHADERS
    if avail_mb >= 6144 and workers >= 4: return MAX_BATCH_SHADERS
    if avail_mb < 2048: return 128
    return BATCH_SHADERS


def eta_seconds(done, total, elapsed):
    """Seconds left at the rate so far, or None before the rate means anything (nothing done, or
    the first seconds of a pass, where one fast batch would promise the moon). The caller shows it
    as an estimate, never a promise: Ori's batches ranged from seconds to minutes"""
    if done <= 0 or total <= done or elapsed < 5: return None
    return elapsed * (total - done) / done


def format_eta(seconds):
    """An estimate a player reads at a glance, in Spanish: 'quedan ~12 min' / 'quedan ~40 s'"""
    if seconds is None: return ''
    if seconds < 90: return f'quedan ~{max(1, round(seconds))} s'
    return f'quedan ~{round(seconds / 60)} min'


def job_fingerprint(job, code):
    """What a translation depends on, without the shader's own key: two keys whose jobs fingerprint
    the same translate to the same SPIR-V (only the reflection's key differs), so the second is a
    copy, not a translation. The key is already a hash of control+code, so identical shaders under
    one key never reach here twice; this catches the same code under different control sections
    whose facts answer identically"""
    h = hashlib.sha256(json.dumps({k: v for k, v in job.items() if k not in ('code', 'key')},
                                  sort_keys=True).encode())
    h.update(b'\0'); h.update(code)
    return h.hexdigest()[:24]


def checkpoint_stem(key, job, code, salt=''):
    """A checkpoint entry's file stem for one translation job: the shader key plus a hash of everything the
    translation depends on that the job itself carries (its stage, facts, attributes, masks -- the 'code' path
    is a temp folder's, so the code bytes hash instead). A later pass that retranslates the same key with a
    changed job (integer inputs, fetch1d, the geometry mask) therefore never reuses the earlier pass's output,
    and neither does a changed code area under the same key. `salt` names what the job does not carry --
    the translator build (the porter passes its fingerprint): the checkpoint folder is stable per game, so
    without it an updated translator would silently reuse the old one's outputs for every shader"""
    h = hashlib.sha256(json.dumps({k: v for k, v in job.items() if k != 'code'}, sort_keys=True).encode())
    if salt:   # no salt keeps the pre-salt stems: entries already paid for stay reusable
        h.update(b'\0'); h.update(str(salt).encode())
    h.update(b'\0'); h.update(code)
    return f'{key}.{h.hexdigest()[:16]}'


def _atomic_copy(src, dst, hash_it=True):
    """Copy src onto dst whole or not at all (a temp file in dst's folder, then a rename): a kill mid-copy
    leaves the old dst, never a truncated one. Returns the copied bytes' sha256"""
    dst = Path(dst); dst.parent.mkdir(parents=True, exist_ok=True)
    # A hard link first: the checkpoint and the work folder sit on the same filesystem on the phone,
    # and linking 52,682 SPIR-V modules (1.2 GB for Ori) instead of copying them is minutes of
    # storage writes the preparation does not do. The hash still reads the bytes (the marker is the
    # integrity proof checkpoint_restore checks); only the write is saved. A link that fails (another
    # filesystem, a filesystem without links) falls back to the copy. The source is never written in
    # place afterwards -- a retranslation unlinks and writes a new file -- so the link cannot change
    # under the checkpoint.
    fd, tmp = tempfile.mkstemp(prefix=f'.{dst.name}.', suffix='.tmp', dir=dst.parent)
    os.close(fd)
    try:
        try:
            os.unlink(tmp); os.link(src, tmp)
        except OSError:
            fd, tmp = tempfile.mkstemp(prefix=f'.{dst.name}.', suffix='.tmp', dir=dst.parent)
            with os.fdopen(fd, 'wb') as out, open(src, 'rb') as inp:
                while chunk := inp.read(1 << 20): out.write(chunk)
        h = None
        if hash_it:
            h = hashlib.sha256()
            with open(tmp, 'rb') as inp:
                while chunk := inp.read(1 << 20): h.update(chunk)
            h = h.hexdigest()
        os.replace(tmp, dst)
        return h
    except BaseException:
        try: os.unlink(tmp)
        except OSError: pass
        raise


def checkpoint_store(checkpoint, work, key, stem, hashes=None):
    """Leave one finished shader's outputs in the checkpoint, atomically: <stem>.spv and <stem>.res.json are
    copied whole, then <stem>.ok -- holding both files' hashes -- is renamed in last as the commit point. A kill
    before the marker leaves an entry whose hashes do not match, which checkpoint_restore refuses and the shader
    is retranslated; a kill after it loses nothing. False when the work folder holds no whole output pair"""
    work, checkpoint = Path(work), Path(checkpoint)
    spv, res = work / f'{key}.spv', work / f'{key}.res.json'
    if not (spv.is_file() and spv.stat().st_size and res.is_file() and res.stat().st_size): return False
    checkpoint.mkdir(parents=True, exist_ok=True)
    # hashes: the pair's hashes when the caller just stored the same outputs in another
    # checkpoint (local + shared): the files are linked again without re-reading gigabytes
    # to hash what was hashed a moment ago. Returns the hashes (truthy), or False as before.
    if hashes:
        _atomic_copy(spv, checkpoint / f'{stem}.spv', hash_it=False)
        _atomic_copy(res, checkpoint / f'{stem}.res.json', hash_it=False)
    else:
        hashes = [_atomic_copy(spv, checkpoint / f'{stem}.spv'), _atomic_copy(res, checkpoint / f'{stem}.res.json')]
    marker = checkpoint / f'{stem}.ok'
    fd, tmp = tempfile.mkstemp(prefix=f'.{stem}.', suffix='.tmp', dir=checkpoint)
    try:
        with os.fdopen(fd, 'w', encoding='utf-8') as f: f.write('\n'.join(hashes) + '\n')
        os.replace(tmp, marker)
    except BaseException:
        try: os.unlink(tmp)
        except OSError: pass
        raise
    return hashes


def checkpoint_restore(checkpoint, work, key, stage, stem):
    """Reuse a checkpointed shader instead of retranslating it: the entry is trusted only when its marker's
    hashes match both files and output() validates the pair (SPIR-V header/entry point, reflection identity).
    Anything else -- no marker, a hash mismatch, a truncated or wrong-stage module -- returns False and the
    caller retranslates the shader. A restored pair lands in the work folder whole (atomic copies)"""
    checkpoint, work = Path(checkpoint), Path(work)
    def refuse():
        # No stale pair in the work folder either: what is retranslated starts from nothing
        for suffix in ('.spv', '.res.json'):
            try: (work / f'{key}{suffix}').unlink()
            except OSError: pass
        return False
    try:
        want = (checkpoint / f'{stem}.ok').read_text(encoding='utf-8').split()
        if len(want) != 2: return refuse()
        for suffix, digest in zip(('.spv', '.res.json'), want):
            data = (checkpoint / f'{stem}{suffix}').read_bytes()
            if hashlib.sha256(data).hexdigest() != digest: return refuse()
        if output(checkpoint, key, stage, stem=stem) is None: return refuse()
        _atomic_copy(checkpoint / f'{stem}.spv', work / f'{key}.spv')
        _atomic_copy(checkpoint / f'{stem}.res.json', work / f'{key}.res.json')
        return True
    except Exception:
        return refuse()
