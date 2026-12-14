# The device's free memory, and how many translation workers it can afford.
#
# The shader translation stage cuts the shaders into bounded batches (shader_products.BATCH_SHADERS) and runs at most one translation
# process per core, a batch at a time. Each of those processes holds the .NET runtime and its own batch, so a phone with little memory
# free runs out of it and the system kills the build (the player sees the port interrupted, with nothing to read). The number of
# processes therefore follows the memory the device has free when the stage starts: plenty of it -> one per core (as before), little
# of it -> fewer, so the build finishes. No extra cap for huge shader counts on 8 GB phones: the batch is bounded, so a worker's memory
# no longer grows with the count (Ori's 52,638 shaders once meant thousands per process and a system kill at ~50%); the free-memory
# cap below is the right and only one, and the checkpoint makes a kill resumable instead of fatal.
#
# The rules live here, apart from the pipeline, so they can be tested without a device: reading the memory is one function, deciding
# the number is another.
import os


def _mb(name, default):
    """A budget in MB from the environment (a number of MB), or the default when it is unset or not a number"""
    try:
        return int(os.environ.get(name, '') or default)
    except ValueError:
        return default


WORKER_MB = _mb('NX2A_MEM_WORKER_MB', 600)    # MB one translation process needs: its runtime and its batch's work
RESERVE_MB = _mb('NX2A_MEM_RESERVE_MB', 800)  # MB kept free for the app, the porter and the system
FLOOR_MB = _mb('NX2A_MEM_FLOOR_MB', 1024)     # MB below which the translation has no room to run at all
MIN_JOBS = 1        # the fewest processes the stage runs with
FORCED_JOBS = 2    # the low-memory mode's ceiling (--low-mem)


def available_mb(path='/proc/meminfo'):
    """The device's free memory in MB (Linux: /proc/meminfo's MemAvailable; None where there is no /proc: a Mac, a Windows)"""
    try:
        with open(path) as f:
            for ln in f:
                if ln.startswith('MemAvailable:'):
                    return int(ln.split()[1]) / 1024
    except OSError:
        pass
    return None


def jobs(avail_mb, cpus, forced=False, worker_mb=None, reserve_mb=None, floor_mb=None):
    """The translation workers to run: as many as the free memory affords, at most one per core.
    avail_mb None (no /proc: a desktop machine) -> one per core, as before.
    0 when the free memory does not even afford one: the caller stops with a clear error instead of being killed.
    forced: the low-memory mode's ceiling."""
    worker_mb = WORKER_MB if worker_mb is None else worker_mb
    reserve_mb = RESERVE_MB if reserve_mb is None else reserve_mb
    floor_mb = FLOOR_MB if floor_mb is None else floor_mb
    if avail_mb is None:
        n = cpus
    elif avail_mb < floor_mb:
        return 0
    else:
        n = max(MIN_JOBS, int((avail_mb - reserve_mb) // worker_mb))
    n = min(n, cpus)
    return min(n, FORCED_JOBS) if forced else n


def basis(avail_mb, forced):
    """What the number of workers was decided on, for the log: the player reads why the build is slow"""
    if forced: return 'forced low (--low-mem)'
    if avail_mb is None: return 'one per core (the device reports no memory)'
    return 'what the free memory affords'


def plan(avail_mb, cpus, forced=False):
    """The whole translation plan: (workers, workers ceiling, batch size) -- one fixed count.

    Edward's Ori runs are the measure. 2026-12-13 afternoon: 52,682 shaders, batches of 256,
    4 workers -- what jobs() afforded from the free memory -- translated in 2,347 s
    (22.4 shaders/s) and finished. That night, with growth toward one worker per core, the same
    phone took over an hour, froze and was closed by the system: the growth check read free
    memory while workers sat between batches and compared it with a finished child's peak, so
    it kept adding .NET processes until eight of them contended for 4 big + 4 little cores,
    swap and heat. More workers than the memory affords is not faster on this phone; it is the
    failure. So the plan is the proven count, fixed: what the free memory affords at the stage's
    start (5 on Edward's latest log: 3,954 MB free), never grown, shrunk by shader_vk.py only
    if a batch dies. The batch stays the proven 256: 512 halves the .NET starts but doubles a
    worker's held work, and the starts were never the cost (a batch of 256 averaged ~45 s)."""
    start = jobs(avail_mb, cpus, forced=forced)
    return start, start, 256
