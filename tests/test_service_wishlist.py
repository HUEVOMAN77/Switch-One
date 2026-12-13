# KYVREN 1.2 Fase 3: el cazador de servicios (porter/service_wishlist.py)
# contra fixtures sintéticos: ranking por peso en fallos, conteo por
# título, importado != llamado, JSON corrupto que no se lee como cero,
# registro solo, zip de «Compartir registro», duplicados y truncados.
# Ningún juego real, ningún stub afirmado como bloqueante.
import json
import sys
import tempfile
import unittest
import zipfile
from pathlib import Path

REPO = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(REPO))
from porter import service_wishlist as sw  # noqa: E402

FS_MOUNT = "_ZN2nn2fs8MountRomEPKc"
FS_OPEN = "_ZN2nn2fs8OpenFileEPNS0_10FileHandleEPKci"
AUDIO = "_ZN2nn5audio10InitializeEv"
PLAIN = "some_plain_c_import"


def summary(title, outcome, frames, called, imports, **extra):
    data = {
        "schema": 1, "outcome": outcome, "title_id": title,
        "mode": "package", "frames": frames,
        "fps_mean": 30.0 if frames > 1 else None,
        "stubs_called": [{"name": n, "calls": c} for n, c in called],
        "stubs_called_total": len(called), "stubs_called_truncated": 0,
        "imports_missing": imports,
        "imports_missing_total": len(imports), "imports_missing_truncated": 0,
    }
    data.update(extra)
    return json.dumps(data)


def write_pack(folder, game, title, summaries):
    """summaries: {sufijo: texto}; escribe game.txt + run-summary<sufijo>.json"""
    folder.mkdir(parents=True, exist_ok=True)
    (folder / "game.txt").write_text(f"game: {game}\ntitle id: {title}\n")
    for suffix, text in summaries.items():
        (folder / f"run-summary{suffix}.json").write_text(text)


class ServiceWishlist(unittest.TestCase):
    def test_service_and_display_name(self):
        self.assertEqual(sw.service_of(FS_MOUNT), "nn::fs")
        self.assertEqual(sw.service_of("_ZNK2nn5audio10InitializeEv"), "nn::audio")
        self.assertIsNone(sw.service_of(PLAIN))
        self.assertIsNone(sw.service_of("_ZN2nn"))
        self.assertEqual(sw.display_name(FS_MOUNT), "nn::fs::MountRom")
        self.assertEqual(sw.display_name(PLAIN), PLAIN)

    def test_ranking_failure_weight_and_title_count(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            # Juego A crashea llamando fs::MountRom; juego B también, y
            # además llama audio en una corrida buena con muchas llamadas:
            # el volumen no debe ganarle al peso en fallos.
            write_pack(root / "a", "Juego A", "0100000000001000", {
                "": summary("0100000000001000", "crashed", 10,
                            [(FS_MOUNT, 3)], [FS_MOUNT, FS_OPEN]),
            })
            write_pack(root / "b", "Juego B", "0100000000002000", {
                "": summary("0100000000002000", "crashed", 5,
                            [(FS_MOUNT, 1), (AUDIO, 9000)], [FS_MOUNT, AUDIO]),
                ".prev": summary("0100000000002000", "exited", 5000,
                                 [(AUDIO, 9000)], [AUDIO]),
            })
            ev = sw.collect([root])
            self.assertEqual(len(ev.runs), 3)
            aggs = sw.aggregate(ev.runs)
            mount, audio = aggs[FS_MOUNT], aggs[AUDIO]
            self.assertEqual(len(mount.titles), 2)
            self.assertEqual(mount.bad_runs, 2)
            self.assertEqual(mount.failure_weight, 1.0)
            self.assertEqual(mount.total_calls, 4)
            self.assertEqual(audio.bad_runs, 1)
            self.assertEqual(audio.ok_runs, 1)
            self.assertEqual(audio.failure_weight, 0.5)
            ranked = sorted((a for a in aggs.values() if a.runs),
                            key=lambda a: a.rank_key())
            self.assertEqual(ranked[0].name, FS_MOUNT)
            # Importado y nunca llamado: existe, pero no rankea.
            self.assertEqual(aggs[FS_OPEN].runs, 0)
            self.assertEqual(aggs[FS_OPEN].imported_runs, 1)
            doc = sw.render_markdown(ev)
            self.assertIn("nn::fs::MountRom", doc)
            self.assertIn("Primer candidato", doc)
            self.assertIn("Importados y nunca llamados", doc)
            rollup = sw.service_rollup(aggs)
            self.assertEqual(rollup["nn::fs"]["bad_runs"], 2)
            self.assertEqual(len(rollup["nn::fs"]["titles"]), 2)

    def test_exited_without_frames_is_early_not_ok(self):
        with tempfile.TemporaryDirectory() as tmp:
            write_pack(Path(tmp) / "a", "Juego A", "0100000000001000", {
                "": summary("0100000000001000", "exited", 0, [(AUDIO, 1)], [AUDIO]),
            })
            ev = sw.collect([tmp])
            self.assertEqual(ev.runs[0].outcome_class, sw.EARLY)
            self.assertEqual(sw.aggregate(ev.runs)[AUDIO].bad_runs, 1)

    def test_corrupt_json_reported_not_zero_stubs(self):
        with tempfile.TemporaryDirectory() as tmp:
            write_pack(Path(tmp) / "a", "Juego A", "0100000000001000", {
                "": '{"outcome": "crashed", "title_id": "0100000000001000", "stubs_called": [{"name": "x"',
                ".prev": summary("0100000000001000", "exited", 900, [], []),
            })
            ev = sw.collect([tmp])
            self.assertEqual(len(ev.runs), 2)
            self.assertTrue(ev.problems)
            corrupt = [r for r in ev.runs if not r.stubs_known]
            self.assertEqual(len(corrupt), 1)
            self.assertEqual(corrupt[0].outcome, "crashed")   # rescatado
            doc = sw.render_markdown(ev)
            self.assertIn("sin datos", doc)
            self.assertIn("no cuentan como cero stubs", doc)

    def test_log_only_and_unimpl_prose_is_not_a_stub(self):
        # La prosa real del encabezado de stubs_report no es un UNIMPL:
        # sin el `(x0=` de hle.c inventaba un stub llamado «when».
        log = (
            "[dm] 0.6s stubs=2 (imports with no implementation yet; each "
            "logs UNIMPL when the game first calls it)\n"
            "[dm] stub service nn::fs: 2 missing\n"
            f"[dm] 1.0s UNIMPL {FS_MOUNT} (x0=0x1 x1=0x2 x2=0x3)\n"
            "[dm] 2.0s stubs called (crash): 1 of 2 imported with no "
            "implementation yet\n"
            f"[dm] stub called 1/1: {FS_MOUNT} (7 calls)\n"
        )
        with tempfile.TemporaryDirectory() as tmp:
            pack = Path(tmp) / "a"
            pack.mkdir()
            (pack / "game.txt").write_text(
                "game: Juego A\ntitle id: 0100000000001000\n")
            (pack / "log.txt").write_text(log)
            ev = sw.collect([tmp])
            self.assertEqual(len(ev.runs), 1)
            run = ev.runs[0]
            self.assertEqual(run.outcome, "crashed")
            self.assertEqual([(s.name, s.calls) for s in run.stubs_called],
                             [(FS_MOUNT, 7)])

    def test_log_names_beyond_summary_truncation(self):
        with tempfile.TemporaryDirectory() as tmp:
            pack = Path(tmp) / "a"
            write_pack(pack, "Juego A", "0100000000001000", {
                "": summary("0100000000001000", "crashed", 3,
                            [(FS_MOUNT, 2)], [FS_MOUNT],
                            stubs_called_truncated=5, imports_missing_truncated=5),
            })
            (pack / "log.txt").write_text(
                f"[dm] UNIMPL {AUDIO} (x0=0x0 x1=0x0 x2=0x0)\n"
                "[dm] stubs called (crash): 6 of 6 imported with no "
                "implementation yet\n")
            ev = sw.collect([tmp])
            names = {s.name: s for s in ev.runs[0].stubs_called}
            self.assertEqual(names[AUDIO].source, "log")
            self.assertIsNone(names[AUDIO].calls)   # llamó, conteo no medido
            self.assertIn("cotas inferiores", sw.render_markdown(ev))

    def test_zip_input_and_duplicate_run_counted_once(self):
        with tempfile.TemporaryDirectory() as tmp:
            text = summary("0100000000001000", "crashed", 10,
                           [(FS_MOUNT, 3)], [FS_MOUNT])
            for name in ("uno.zip", "dos.zip"):
                with zipfile.ZipFile(Path(tmp) / name, "w") as zf:
                    zf.writestr("game.txt",
                                "game: Juego A\ntitle id: 0100000000001000\n")
                    zf.writestr("run-summary.json", text)
                    zf.writestr("log.txt", "[dm] stubs called (crash): "
                                           "1 of 1 imported with no "
                                           "implementation yet\n")
            ev = sw.collect([Path(tmp) / "uno.zip", Path(tmp) / "dos.zip"])
            self.assertEqual(len(ev.runs), 1)
            self.assertEqual(ev.duplicates, 1)

    def test_zero_stubs_honest_no_candidate(self):
        with tempfile.TemporaryDirectory() as tmp:
            write_pack(Path(tmp) / "a", "Juego A", "0100000000001000", {
                "": summary("0100000000001000", "crashed", 383, [], []),
            })
            doc = sw.render_markdown(sw.collect([tmp]))
            self.assertIn("Ningún stub llamado", doc)
            self.assertNotIn("Primer candidato", doc)

    def test_cli_writes_doc_and_missing_path_fails(self):
        with tempfile.TemporaryDirectory() as tmp:
            write_pack(Path(tmp) / "a", "Juego A", "0100000000001000", {
                "": summary("0100000000001000", "exited", 900, [], []),
            })
            out = Path(tmp) / "SERVICE_WISHLIST.md"
            self.assertEqual(sw.main([tmp, "--out", str(out)]), 0)
            self.assertIn("SERVICE_WISHLIST", out.read_text())
            self.assertEqual(
                sw.main([str(Path(tmp) / "no-existe"), "--out", str(out)]), 2)


if __name__ == "__main__":
    unittest.main()
