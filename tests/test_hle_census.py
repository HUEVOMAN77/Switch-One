"""The base-services census (universal layer, Fase 2): the nn::* surface the host intercepts, verified from the source.

A game without a profile boots on these interceptions alone: the SDK module runs natively and every call that would
reach the kernel or a service lands in an HLE_FORCE entry (dm/host/hle.h), an NVN entry (dm/gfx/nvn/hle_nvn.c) or a
named stub with the safe empty answer (dm/host/hle.c). This census holds the shape of that surface without a phone:
no mangled name registered twice (the loader takes the first hit, so a duplicate silently shadows), every forced
take-over states its reason, the boot services a game asks for first (fs, oe, hid, time, pl, settings, account,
audio, vi) keep their depth, and the specific entry points Celeste's route to its menu needs are present. It counts
registrations in the source, not calls: which of them a given game calls is the run log's stubs-called report.
"""
import collections
import re
import unittest
from pathlib import Path

REPO = Path(__file__).resolve().parents[1]
DM = REPO / 'nxnative' / 'dm'

# HLE_FORCE("mangled", "why", ...), HLE_FORCE_BIG likewise, HLE_FORCE_IF(gate, "mangled", "why", ...), HLE("mangled", ...)
FORCE = re.compile(r'\b(HLE_FORCE(?:_BIG|_IF)?)\s*\(\s*"([^"]*)"\s*,\s*"([^"]+)"(?:\s*,\s*"([^"]*)")?')
PLAIN = re.compile(r'\bHLE\s*\(\s*"([^"]+)"')
NVN = re.compile(r'^NVN\(([A-Za-z0-9_]+)', re.M)


def registrations():
    """(mangled name, kind, why or None, file) for every HLE / HLE_FORCE registration in the host, gfx and android trees."""
    out = []
    for base in (DM / 'host', DM / 'gfx', DM / 'android'):
        for path in sorted(base.rglob('*.c')):
            text = path.read_text(encoding='utf-8', errors='replace')
            for m in FORCE.finditer(text):
                kind = m.group(1)
                if kind == 'HLE_FORCE_IF':   # (gate, mangled, why, ...): the gate is the first quoted string
                    out.append((m.group(3), kind, m.group(4), path.name))
                else:                        # (mangled, why, ...)
                    out.append((m.group(2), kind, m.group(3), path.name))
            for m in PLAIN.finditer(text):
                out.append((m.group(1), 'HLE', None, path.name))
    return out


def service_of(name):
    m = re.match(r'_ZNK?2nn(\d+)([A-Za-z]+)', name)
    return m.group(2)[:int(m.group(1))] if m else None


class Census(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.regs = registrations()
        cls.names = [n for n, _, _, _ in cls.regs]
        cls.by_service = collections.Counter(s for s in map(service_of, cls.names) if s)

    def test_no_name_is_registered_twice(self):
        dup = [n for n, c in collections.Counter(self.names).items() if c > 1]
        self.assertEqual(dup, [], 'a duplicate registration shadows silently in the loader')

    def test_every_forced_takeover_states_its_reason(self):
        bare = [n for n, kind, why, _ in self.regs if kind != 'HLE' and not (why or '').strip()]
        self.assertEqual(bare, [])

    def test_the_surface_is_the_size_the_layer_claims(self):
        # 771 forced take-overs + plain HLE at Fase 2; the floor keeps a file dropped from the build from passing quietly.
        self.assertGreaterEqual(len(self.names), 750)
        nvn = NVN.findall((DM / 'gfx' / 'nvn' / 'hle_nvn.c').read_text(encoding='utf-8', errors='replace'))
        self.assertEqual(len(nvn), len(set(nvn)), 'an NVN entry registered twice')
        self.assertGreaterEqual(len(nvn), 400)

    def test_boot_services_keep_their_depth(self):
        # What every game asks for on the way to its menu (FASE0 census): files, lifecycle, input, clock, fonts,
        # settings, the one user, sound and the display. Floors sit a little under the Fase 2 counts.
        floors = {'fs': 70, 'hid': 80, 'oe': 50, 'audio': 45, 'account': 38, 'time': 30,
                  'vi': 15, 'pl': 8, 'settings': 5, 'sf': 9, 'err': 6, 'diag': 5}
        for service, floor in floors.items():
            self.assertGreaterEqual(self.by_service[service], floor, f'nn::{service} shrank below its boot depth')

    def test_celeste_route_to_the_menu_is_covered(self):
        # The entry points on Celeste's universal route (MonoGame + FMOD, main + sdk): RomFS mount, operation mode,
        # pads and touch, the clock, shared fonts, the preselected user and the default audio out.
        needed = [
            '_ZN2nn2fs8MountRomEPKc',
            '_ZN2nn2oe16GetOperationModeEv',
            '_ZN2nn3hid14InitializeNpadEv',
            '_ZN2nn3hid21InitializeTouchScreenEv',
            '_ZN2nn3hid13GetNpadStatesEPNS0_16NpadFullKeyStateEiRKj',
            '_ZN2nn4time10InitializeEv',
            '_ZN2nn2pl17GetSharedFontSizeENS0_14SharedFontTypeE',
            '_ZN2nn7account19OpenPreselectedUserEPNS0_10UserHandleE',
            '_ZN2nn5audio19OpenDefaultAudioOutEPNS0_8AudioOutERKNS0_17AudioOutParameterE',
            '_ZN2nn2sf4hipc20ConnectToHipcServiceEPNS_3svc6HandleEPKc',
        ]
        for name in needed:
            self.assertIn(name, self.names)

    def test_sound_and_video_route_is_covered(self):
        # Fase 4: the route a game without a profile sounds and plays movies by -- AudioOut (FMOD's output, Celeste),
        # the AudioRenderer both open forms, movie::Decoder both constructors, and hardware Opus swapped for software.
        needed = [
            '_ZN2nn5audio12OpenAudioOutEPNS0_8AudioOutEPNS_2os11SystemEventEPKcRKNS0_17AudioOutParameterE',
            '_ZN2nn5audio13StartAudioOutEPNS0_8AudioOutE',
            '_ZN2nn5audio20AppendAudioOutBufferEPNS0_8AudioOutEPNS0_14AudioOutBufferE',
            '_ZN2nn5audio25GetReleasedAudioOutBufferEPNS0_8AudioOutE',
            '_ZN2nn5audio17OpenAudioRendererEPNS0_19AudioRendererHandleEPNS_2os11SystemEventERKNS0_22AudioRendererParameterEPvm',
            '_ZN2nn5audio17OpenAudioRendererEPNS0_19AudioRendererHandleERKNS0_22AudioRendererParameterEPvm',
            '_ZN5movie7DecoderC1ENS_11DecoderTypeENS_19DecoderOutputFormatENS_11DecoderModeEi',
            '_ZN5movie7DecoderC1ENS_11DecoderTypeENS_19DecoderOutputFormatENS_11DecoderModeE',
            '_ZN5movie7Decoder24SendInputBufferForDecodeEiiilj',
            '_ZN2nn5codec19HardwareOpusDecoderC1Ei',
        ]
        for name in needed:
            self.assertIn(name, self.names)

    def test_safe_answers_for_the_offline_services_exist(self):
        # The services answered safe instead of recreated (online, friends, store, amiibo, NFC, IR camera, parental):
        # a game asking for them gets the offline branch, not a boot failure.
        for service in ('friends', 'ec', 'nfp', 'nfc', 'irsensor', 'pctl', 'prepo', 'socket', 'nifm', 'ssl'):
            self.assertGreater(self.by_service[service], 0, f'nn::{service} has no safe answer')


if __name__ == '__main__':
    unittest.main()
