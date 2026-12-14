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
    """The whole translation plan: (workers to start with, workers it may grow to, batch size).

    Edward's Ori run (2026-12-13) is the measure: 52,682 shaders, batches of 256, 4 workers --
    what jobs() afforded from the free memory -- took 2,347 s of translation (22.4 shaders/s).
    That is the memory rule working as written, and it is too slow: the Nova 10 has 8 cores and
    half of them sat idle because the 600 MB/worker budget is a guess, not a measurement. So the
    plan starts at the proven count and lets shader_vk.py grow the concurrency while the measured
    peak of a finished translator process and the free memory it re-reads say another worker
    fits, up to one per core (the low-memory mode keeps its ceiling). A batch death shrinks it
    again. The batch follows the memory per starting worker (shader_products.batch_size's rule,
    mirrored here so the porter need not import the tools): room to spare, 512 a batch and half
    the .NET starts; tight, 128 so more workers fit. At Ori's measured rate, 6 workers is ~26 min
    of translation and 8 is ~20 min, if the memory and the little cores let it scale that far --
    the estimate the progress line shows is measured live, not this arithmetic."""
    start = jobs(avail_mb, cpus, forced=forced)
    cap = min(cpus, FORCED_JOBS) if forced else cpus
    if avail_mb is None or start < 1:
        batch = 256
    elif avail_mb >= 6144 and start >= 4:
        batch = 512   # room to spare: half the .NET starts
    elif avail_mb < 2048:
        batch = 128   # tight: a smaller batch holds less, so the concurrency can still grow
    else:
        batch = 256   # the proven middle (Ori's run)
    return start, max(start, cap), batch
