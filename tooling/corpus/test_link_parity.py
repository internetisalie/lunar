"""TYPE-25-06 Phase 2: link_parity.py."""
import json
import tempfile
import unittest
from pathlib import Path

import link_parity as lp


def classified(counts: dict[str, int]) -> list[tuple[str, str]]:
    return [(cls, "cite") for cls, n in counts.items() for _ in range(n)]


def sweep_rows(known: int = 23042, equal: int = 21348) -> list[str]:
    return [json.dumps({"engineKnownPaths": known - 42, "engineKnownEqual": equal - 48}),
            json.dumps({"engineKnownPaths": 42, "engineKnownEqual": 48})]


class SampleTest(unittest.TestCase):
    def test_sample(self):
        population = [f"p{i:02d}" for i in range(10)]
        self.assertEqual(lp.sample(population, 3), ["p05", "p02", "p04"])

    def test_draw(self):
        rows = [f"p{i:02d}" for i in range(9, -1, -1)]
        self.assertEqual(lp.draw(rows, 3), ["S01 p05", "S02 p02", "S03 p04"])

    def test_draw_small(self):
        drawn = lp.draw(["b", "a"], 5)
        self.assertEqual([row[:3] for row in drawn], ["S01", "S02"])
        self.assertEqual({row[4:] for row in drawn}, {"a", "b"})


class StatisticsTest(unittest.TestCase):
    def test_wilson(self):
        self.assertEqual(lp.round4(lp.wilson_lower(80, 200)), "0.3346")
        self.assertEqual(lp.wilson_lower(0, 200), 0.0)

    def test_exports(self):
        passing = classified({lp.ENGINE_WRONG: 81, lp.EQUIVALENT: 119})
        failing = classified({lp.ENGINE_WRONG: 80, lp.EQUIVALENT: 120})
        self.assertEqual(
            lp.exports(sweep_rows(), passing),
            "known=23042 equal=21348 mismatches=1694 sample=200 engineWrong=81 "
            "lower=0.3394 exclusion=574 coverage=0.9502 verdict=PASS",
        )
        self.assertEqual(
            lp.exports(sweep_rows(), failing),
            "known=23042 equal=21348 mismatches=1694 sample=200 engineWrong=80 "
            "lower=0.3346 exclusion=566 coverage=0.9498 verdict=FAIL",
        )

    def test_classes(self):
        rows = [(lp.ENGINE_WRONG, "c"), (lp.LINKED_WRONG, "c"), (lp.ENGINE_WRONG, "")]
        self.assertEqual(
            lp.classes(rows), "engine-wrong=1 linked-wrong=2 both-wrong=0 equivalent=0 verdict=FAIL")


class FilesTest(unittest.TestCase):
    def test_findings(self):
        with tempfile.TemporaryDirectory() as raw:
            directory = Path(raw)
            write(directory, "m__a.lua", ["L1@0 HYPOTHESIS a [x]", "L2@5 ERROR b [y]"],
                  ["L1@0 HYPOTHESIS c [x]", "L2@5 ERROR b [y]", "L3@9 WARNING d [z]"])
            write(directory, "m__b.lua", ["L1@0 HYPOTHESIS a [x]"], ["L1@0 HYPOTHESIS c [x]"])
            rows, summary = lp.findings(directory)
        self.assertEqual(rows, ["m\ta.lua\tON\t3\t9\tWARNING\td\tz"])
        self.assertEqual(summary, "files=2 visibleFiles=1 hypothesisOnlyFiles=1 findings=1")

    def test_corpus(self):
        with tempfile.TemporaryDirectory() as raw:
            off, on = Path(raw, "off"), Path(raw, "on")
            off.mkdir()
            on.mkdir()
            finding = lambda path, line, msg, count=1: {
                "rule": "R", "path": path, "line": line, "column": 1, "message": msg, "count": count}
            off.joinpath("m.json").write_text(json.dumps(
                {"findings": [finding("a.lua", 1, "x"), finding("a.lua", 2, "y", 2)]}))
            on.joinpath("m.json").write_text(json.dumps(
                {"findings": [finding("a.lua", 2, "y"), finding("b.lua", 3, "z")]}))
            rows, summary = lp.corpus(off, on)
        self.assertEqual(rows, ["m\tOFF\tR\ta.lua\t1\t1\tx", "m\tOFF\tR\ta.lua\t2\t1\ty", "m\tON\tR\tb.lua\t3\t1\tz"])
        self.assertEqual(summary, "members=1 changed=3")


def write(directory: Path, name: str, off: list[str], on: list[str]) -> None:
    stem = name
    directory.joinpath(f"{stem}.off.txt").write_text("\n".join(["status=ok digest=1"] + off) + "\n")
    directory.joinpath(f"{stem}.on.txt").write_text("\n".join(["status=ok digest=2"] + on) + "\n")


if __name__ == "__main__":
    unittest.main()
