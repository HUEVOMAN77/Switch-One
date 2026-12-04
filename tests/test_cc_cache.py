"""Regression tests for tests/cc_cache.py: MinGW gcc on Windows appends `.exe` to an extensionless
`-o` output, so the cache must take the file the compiler actually wrote, and a cache hit must land it
where the caller can run it. The fake compiler is the test interpreter running a script (a bare .py is
not executable on Windows), passed as `cc=sys.executable` with the script as its first flag."""
import os
import shutil
import stat
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO / 'tests'))
from cc_cache import compile_cached  # noqa: E402


def _write_fake_cc(path, mode):
    """A fake compiler: `-dumpversion` answers, `-o <out>` writes the output the way `mode` asks —
    `exe` writes `<out>.exe` only (MinGW on Windows), `plain` writes `<out>`, `nothing` exits 0
    without writing anything."""
    path.write_text(
        '#!' + sys.executable + '\n'
        'import sys\n'
        f'MODE = {mode!r}\n'
        'args = sys.argv[1:]\n'
        "if '-dumpversion' in args:\n"
        "    print('9.9-fake')\n"
        '    sys.exit(0)\n'
        "if '-o' in args:\n"
        "    out = args[args.index('-o') + 1]\n"
        "    if MODE == 'exe':\n"
        "        out += '.exe'\n"
        "    elif MODE == 'nothing':\n"
        '        sys.exit(0)\n'
        "    with open(out, 'wb') as f:\n"
        "        f.write(b'fake-binary')\n"
        'sys.exit(0)\n',
        encoding='utf-8')
    path.chmod(path.stat().st_mode | stat.S_IXUSR | stat.S_IXGRP | stat.S_IXOTH)


class CompileCached(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp(prefix='nx2a_cc_cache_'))
        self.addCleanup(shutil.rmtree, self.dir, ignore_errors=True)
        env = mock.patch.dict(os.environ, {'NX2A_TEST_CC_CACHE': str(self.dir / 'cache')})
        env.start()
        self.addCleanup(env.stop)
        self.src = self.dir / 'check.c'
        self.src.write_text('int main(void) { return 0; }\n', encoding='utf-8')

    def _compile(self, mode, out):
        """Run compile_cached with the fake compiler for `mode`; returns the result."""
        fake = self.dir / f'fake-cc-{mode}.py'
        _write_fake_cc(fake, mode)
        return compile_cached(sys.executable, [str(fake), '-std=c11'], self.src, out)

    def _runnable(self, out):
        """Where the caller runs the binary as `out`: `out.exe` on Windows, `out` itself on POSIX."""
        return Path(str(out) + '.exe') if os.name == 'nt' else out

    def test_mingw_style_exe_output_is_cached_and_reused(self):
        """MinGW gcc writes <out>.exe for an extensionless -o: the miss must not raise
        FileNotFoundError, and the hit must land the binary where the caller runs it."""
        out = self.dir / 'check'
        first = self._compile('exe', out)
        self.assertEqual(first.returncode, 0, first.stderr)
        self.assertTrue(Path(str(out) + '.exe').is_file())   # the compiler wrote this, not `out`
        second = self._compile('exe', out)
        self.assertEqual(second.returncode, 0, second.stderr)
        runnable = self._runnable(out)
        self.assertTrue(runnable.is_file())
        self.assertEqual(runnable.read_bytes(), b'fake-binary')

    def test_plain_output_is_cached_and_reused(self):
        out = self.dir / 'check'
        self.assertEqual(self._compile('plain', out).returncode, 0)
        self.assertTrue(out.is_file())
        self.assertEqual(self._compile('plain', out).returncode, 0)
        self.assertEqual(self._runnable(out).read_bytes(), b'fake-binary')

    def test_compiler_exiting_zero_without_output_is_a_failure_not_a_crash(self):
        """A compiler that exits 0 but writes no output comes back as a failed result naming the
        missing file, so callers report it instead of the cache crashing on the copy."""
        out = self.dir / 'check'
        r = self._compile('nothing', out)
        self.assertNotEqual(r.returncode, 0)
        self.assertIn(str(out), r.stderr)


if __name__ == '__main__':
    unittest.main()
