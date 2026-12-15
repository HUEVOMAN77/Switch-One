# KYVREN universal recompilation method (Edward, 2026-12-15).
#
# One method for every game, profile or universal: seal the shader
# inventory, translate it under a bounded supervisor, verify the whole
# bundle, and only then mark the pack ready. There is no on-the-fly
# empty bundle and no shaderless best-effort pack: an incomplete bundle
# is a resumable preparation, never a ready game. Packages that already
# work are not touched by this module; reuse is decided by the caller
# from the sealed input key, exactly as before.
#
# Balance: the checkpoint and the captures are kept on disk until the
# bundle verifies whole (more space, on purpose), while concurrency is
# capped by free memory and SoC temperature and degrades on its own if
# the system kills a translation attempt, so a big game slows down
# instead of freezing or rebooting the phone.
import hashlib, json, os, re
from dataclasses import dataclass
from pathlib import Path

METHOD = 'kyvren-universal-recompiler-v1'
MANIFEST_NAME = 'recompiler-manifest.json'

_DEATH_RX = re.compile(
    r'exit code (-\d+|137)\b|MemoryError|OutOfMemory|Cannot allocate memory|Killed|timed out|timeout',
    re.IGNORECASE)


@dataclass(frozen=True)
class Plan:
    workers: int
    batch: int
    attempt: int = 1

    def degraded(self):
        """The next, gentler plan after a system kill: half the workers
        and half the batch, never below one worker / 32 per batch."""
        return Plan(max(1, self.workers // 2), max(32, self.batch // 2), self.attempt + 1)


def plan_for(avail_mb, temp_c=None, jobs_cap=0, app=False):
    """The bounded plan for this device right now.

    Memory decides the ceiling, temperature only lowers it, and the
    app cap (4 on the phone) and an explicit --jobs cap still win.
    Below 900 MB free there is no safe plan: fail in Spanish with the
    checkpoint intact instead of being killed mid-translation."""
    if avail_mb is None:
        workers, batch = 2, 128
    elif avail_mb >= 3500:
        workers, batch = 4, 256
    elif avail_mb >= 2500:
        workers, batch = 3, 192
    elif avail_mb >= 1600:
        workers, batch = 2, 128
    elif avail_mb >= 900:
        workers, batch = 1, 64
    else:
        raise ValueError(
            f'solo quedan {avail_mb:.0f} MB de memoria libre: la recompilación universal '
            'no tiene espacio seguro para correr; cerrá las demás apps y volvé a preparar, '
            'retoma del checkpoint sin empezar de cero')
    if temp_c is not None:
        if temp_c >= 76:
            workers, batch = min(workers, 1), min(batch, 64)
        elif temp_c >= 68:
            workers, batch = min(workers, 2), min(batch, 128)
        elif temp_c >= 62:
            workers, batch = min(workers, 3), min(batch, 192)
    if app:
        workers = min(workers, 4)
    if jobs_cap and jobs_cap > 0:
        workers = min(workers, jobs_cap)
    return Plan(max(1, workers), batch)


def inventory(pkg, captures):
    """Seal what is about to be translated: file counts and sizes of the
    split package plus the run-time captures, hashed by name and size.
    Content hashing gigabytes on the phone would cost the very flash
    and heat this method protects; the bundle check afterwards is the
    content proof."""
    h = hashlib.sha256()
    files = total = 0
    pkg = Path(pkg)
    if pkg.is_dir():
        for p in sorted(pkg.rglob('*')):
            if p.is_file():
                size = p.stat().st_size
                files += 1
                total += size
                h.update(f'{p.relative_to(pkg)}:{size}\n'.encode())
    cap = Path(captures)
    names = sorted(p.name for p in cap.glob('*.bin')) if cap.is_dir() else []
    for name in names:
        h.update(f'capture:{name}\n'.encode())
    return {'package_files': files, 'package_bytes': total,
            'captures': len(names), 'seal': h.hexdigest()}


def write_manifest(folder, phase, **fields):
    """The preparation's own record, written atomically before each
    heavy phase: if the system kills the phone, the next log says
    exactly which phase of which method was running. Best effort."""
    try:
        folder = Path(folder)
        folder.mkdir(parents=True, exist_ok=True)
        data = {'method': METHOD, 'phase': phase}
        data.update(fields)
        tmp = folder / (MANIFEST_NAME + f'.part{os.getpid()}')
        tmp.write_text(json.dumps(data, ensure_ascii=False, sort_keys=True) + '\n', encoding='utf-8')
        tmp.replace(folder / MANIFEST_NAME)
        return data
    except OSError:
        return None


def is_death(error):
    return bool(_DEATH_RX.search(str(error)))


def run_supervised(run_once, plan, max_attempts=3, on_retry=None):
    """Run one translation attempt; if the system kills it (signal,
    OOM, timeout), degrade the plan and run again from the checkpoint.
    Ordinary translation errors are not retried: they would fail the
    same way three times and heat the phone for nothing."""
    current = plan
    while True:
        try:
            return run_once(current)
        except Exception as e:
            if current.attempt >= max_attempts or not is_death(e):
                raise
            nxt = current.degraded()
            if on_retry is not None:
                on_retry(current, nxt, e)
            current = nxt


def verify_complete(count, expected, complete):
    """The ready gate: the whole sealed inventory, or not ready."""
    if count == 0 or expected == 0:
        raise ValueError('la recompilación universal no tradujo ningún shader: '
                         'preparación incompleta reanudable, el juego no quedó listo')
    if not complete or count != expected:
        raise ValueError(f'la recompilación universal quedó incompleta ({count:,} de {expected:,} '
                         'shaders): el juego no quedó listo; volvé a preparar y retoma del '
                         'checkpoint, solo traduce los que faltan')
    return count
