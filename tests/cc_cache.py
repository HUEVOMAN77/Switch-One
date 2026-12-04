"""A compile cache for the C harness tests (not a test module): the same harness with the same compiler, flags and
sources compiles once per machine, and later runs reuse the binary. The cache key hashes the compiler identity, every
argument and the text of every source (and every header sitting directly in an include directory), so a moved or
changed source recompiles. A failed compile is never cached. Set NX2A_TEST_CC_CACHE to move the cache, or to 0/off
to compile without it (`.cache/` is already git-ignored)."""
import hashlib
import os
import shutil
import subprocess
from functools import lru_cache
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent


def _cache():
    where = os.environ.get('NX2A_TEST_CC_CACHE')
    if where is not None:
        return None if where.strip().lower() in ('', '0', 'off') else Path(where)
    return REPO / '.cache' / 'test-cc'


@lru_cache(maxsize=None)
def _version(cc):
    r = subprocess.run([cc, '-dumpversion'], capture_output=True, text=True)
    return r.stdout.strip() if r.returncode == 0 else 'unknown'


def _key(cc, flags, sources, post):
    h = hashlib.sha256()
    h.update(_version(cc).encode())
    h.update((shutil.which(cc) or cc).encode())
    for part in (*flags, *sources, *post):
        part = str(part)
        h.update(part.encode())
        p = Path(part)
        if p.is_file():
            h.update(p.read_bytes())
        elif p.is_dir():
            for f in sorted(p.rglob('*.h')):
                h.update(f.relative_to(p).as_posix().encode())
                h.update(f.read_bytes())
    return h.hexdigest()


def _produced(out):
    """The file `[cc ... -o out]` actually wrote: MinGW gcc appends `.exe` when the output name has no
    extension, so on Windows `out` itself never appears (the compile still exits 0)."""
    out = Path(out)
    if out.is_file():
        return out
    exe = Path(str(out) + '.exe')
    return exe if exe.is_file() else None


def _runnable(out):
    """Where a cached binary must land so the caller can run it as `out`: Windows only finds
    `out.exe`, POSIX runs `out` itself. Only a name without an extension gains `.exe` — that is
    the name MinGW appends it to."""
    out = Path(out)
    if os.name == 'nt' and not out.suffix:
        return Path(str(out) + '.exe')
    return out


def compile_cached(cc, flags, sources, out, post=()):
    """Compile `sources` as [cc, *flags, *sources, *post, '-o', out], through the cache. Returns the subprocess
    result; a cache hit comes back as a completed, successful process. A compiler that exits 0 without writing
    its output comes back as a failed result naming the missing file, so callers report it instead of the cache
    crashing on the copy (that is what MinGW's missing `.exe` used to do)."""
    sources = (sources,) if isinstance(sources, (str, Path)) else tuple(str(s) for s in sources)
    flags, post = tuple(flags), tuple(post)
    cache = _cache()
    if cache is not None:
        binary = cache / _key(str(cc), flags, sources, post)
        if binary.is_file():
            shutil.copy2(binary, _runnable(out))
            return subprocess.CompletedProcess([cc], 0, '', '')
    r = subprocess.run([cc, *flags, *sources, *post, '-o', str(out)], capture_output=True, text=True)
    if r.returncode == 0:
        produced = _produced(out)
        if produced is None:
            return subprocess.CompletedProcess(r.args, 1, r.stdout,
                (r.stderr or '') + f"\n{cc} exited 0 but did not write the -o output file {out}")
        if cache is not None:
            cache.mkdir(parents=True, exist_ok=True)
            tmp = cache / f'.{os.getpid()}.tmp'
            shutil.copy2(produced, tmp)
            os.replace(tmp, binary)
    return r
