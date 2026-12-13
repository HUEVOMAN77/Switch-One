"""Automatic FPSLocker on the universal route (KYVREN Sistema Dual, Fase 1).

The classic route lifts a game's own frame limit only when the player asks
(--fps60: the profile's cap, else the FPSLocker-Warehouse config of the exact
main build, porter/fpslocker.py). A universal pack has no profile, so it used
to refuse --fps60 outright. Now the universal preparation does the same build-
exact lookup on its own: the survey knows the main build, the config of that
build (and no other) is fetched and converted by the rules that already exist,
and a config the host cannot apply whole is refused whole, as before.

The player's explicit choice always wins, in this order:
  1. --no-fps-auto on the command line (Options.fps_auto False): never.
  2. --fps60 / --fps-auto asked now: the player asked; apply. A choice made
     now beats the old pack's row below.
  3. fps_target in the previous pack's settings.txt: 0 is the player's own
     "the game's own limit" (FpsTargetSettings writes it on purpose), 30 is a
     cap they chose; neither is overridden by the automatic 60. 60 agrees.
  4. Nothing said: automatic on the universal route, off on the classic one
     (the classic route's behaviour does not change).
"""
from pathlib import Path

TARGET = 60   # the automatic target; the rows carry 30 too, the player can still pick 30 in the game


def settings_value(text, key):
    """One key's value in a settings.txt body, or None when the row is absent.
    The last row wins, as the host's settings_load reads it."""
    value = None
    for line in (text or '').splitlines():
        k, eq, v = line.partition('=')
        if eq and k.strip() == key:
            value = v.strip()
    return value


def pack_fps_target(pack):
    """The player's fps_target in a pack's settings.txt as an int, or None when
    they never chose (no pack, no file, no row, or a value the app never
    writes: an unreadable choice is not a choice)."""
    try:
        text = (Path(pack) / 'settings.txt').read_text(encoding='utf-8')
    except OSError:
        return None
    raw = settings_value(text, 'fps_target')
    if raw is None:
        return None
    try:
        value = int(raw)
    except ValueError:
        return None
    return value if value in (0, 30, 60) else None


def decide(universal, fps60, fps_auto, pack_target):
    """Whether this preparation applies the FPSLocker config, as
    (apply, reason). Pure: the caller says the reason in the port log, so an
    automatic choice is never silent and a refusal names whose choice won."""
    if fps_auto is False:
        return False, 'the player turned the automatic frame-rate lift off (--no-fps-auto)'
    if fps60 or fps_auto:
        return True, 'the player asked for 60 fps'
    if pack_target in (0, 30):
        return False, (f'the player chose fps_target={pack_target} for this game '
                       f'({"the game\'s own limit" if pack_target == 0 else "30 fps"}); the automatic lift does not override it')
    if pack_target == 60:
        return True, 'the player chose fps_target=60 for this game'
    if universal:
        return True, 'automatic on the universal route (the FPSLocker config of this exact build, when the warehouse has one)'
    return False, 'the classic route lifts the frame limit only with --fps60'


def env_rows_for_pack(rows, pack):
    """The fps env rows with DM_FPS_LOCKS naming the file where this pack
    actually lives. The pipeline writes the classic install's folder
    (/sdcard/Android/data/<package>/files); the app's pack lives in its own
    ports folder, and the host fopen()s the row as written (hle_fpslock.c), so
    a row naming the classic folder would silently not apply in the app."""
    out = []
    for row in rows:
        if row.startswith('DM_FPS_LOCKS='):
            out.append(f'DM_FPS_LOCKS={Path(pack) / "fpslock.tsv"}')
        else:
            out.append(row)
    return out


def main_build_id(path):
    """The main module's build ID (32 hex digits) from its NSO header alone, or
    '' when the file is not there or is not an NSO. The header carries it at
    0x40 (fpslocker.nso_image reads the same bytes after decompressing the
    whole image; matching a driver rule needs only the identity)."""
    try:
        with open(path, 'rb') as f:
            head = f.read(0x50)
    except OSError:
        return ''
    if len(head) < 0x50 or head[:4] != b'NSO0':
        return ''
    return head[0x40:0x50].hex()
