#!/usr/bin/env python3
"""TYPE-25-06 Phase 2: the parity gate's tooling (TYPE-25 design 4.2, DR-11).

Subcommands:
  findings <dir>                        differing findings of `LuaLinkParityFindingsTest`'s off/on file pairs
  draw <population.tsv> <n>             DR-11's sample, `S<nn> <row>`, from `java.util.Random(25)`
  exports <sweep.jsonl> <classified.tsv>   the export-paths verdict (Wilson bound on `engine-wrong`)
  classes <classified.tsv>              the class counts of a classified sample, and its verdict
  corpus <off-dir> <on-dir>             the corpus findings that differ between two `build/corpus-findings` dirs
"""
from __future__ import annotations

import json
import math
import re
import sys
from collections import Counter
from decimal import ROUND_HALF_UP, Decimal
from pathlib import Path
from typing import Iterable, Sequence

SEED = 25
Z = 1.96
PASS_COVERAGE = 0.95
HYPOTHESIS = "HYPOTHESIS"
ENGINE_WRONG = "engine-wrong"
LINKED_WRONG = "linked-wrong"
BOTH_WRONG = "both-wrong"
EQUIVALENT = "equivalent"
FINDING = re.compile(r"^L(\d+)@(\d+) (\S+) (.*) \[(.*)\]$")
MASK48 = (1 << 48) - 1
MULTIPLIER = 0x5DEECE66D


class JavaRandom:
    """`java.util.Random`: the 48-bit LCG, `next(bits)` and `nextInt(bound)`."""

    def __init__(self, seed: int) -> None:
        self.seed = (seed ^ MULTIPLIER) & MASK48

    def next(self, bits: int) -> int:
        self.seed = (self.seed * MULTIPLIER + 0xB) & MASK48
        value = self.seed >> (48 - bits)
        return value - (1 << 32) if value >= (1 << 31) else value

    def next_int(self, bound: int) -> int:
        if bound & -bound == bound:
            return (bound * self.next(31)) >> 31
        while True:
            bits = self.next(31)
            value = bits % bound
            if bits - value + (bound - 1) < (1 << 31):
                return value


def sample(population: Sequence[str], n: int) -> list[str]:
    """`Collections.shuffle(population, Random(25))`, then the first `n`."""
    if n > len(population):
        raise ValueError(f"sample larger than population: {n} > {len(population)}")
    shuffled = list(population)
    rng = JavaRandom(SEED)
    for i in range(len(shuffled), 1, -1):
        j = rng.next_int(i)
        shuffled[i - 1], shuffled[j] = shuffled[j], shuffled[i - 1]
    return shuffled[:n]


def round4(value: float) -> str:
    return str(Decimal(repr(value)).quantize(Decimal("0.0001"), ROUND_HALF_UP))


def wilson_lower(w: int, n: int) -> float:
    p = w / n
    root = math.sqrt(p * (1 - p) / n + Z * Z / (4 * n * n))
    return max(0.0, (p + Z * Z / (2 * n) - Z * root) / (1 + Z * Z / n))


def read_rows(path: Path) -> list[list[str]]:
    lines = path.read_text(encoding="utf-8").splitlines()
    return [line.split("\t") for line in lines if line.strip()]


def classified(path: Path) -> list[tuple[str, str]]:
    """`(class, citation)` of each row of a classified sample (`member file path class citation`)."""
    rows = [row + [""] * (5 - len(row)) for row in read_rows(path)]
    return [(row[3], row[4].strip()) for row in rows]


def exports(sweep: Iterable[str], rows: Sequence[tuple[str, str]]) -> str:
    sweep_rows = [json.loads(line) for line in sweep if line.strip()]
    known = sum(row["engineKnownPaths"] for row in sweep_rows)
    equal = sum(row["engineKnownEqual"] for row in sweep_rows)
    mismatches = known - equal
    n = len(rows)
    w = sum(1 for cls, citation in rows if cls == ENGINE_WRONG and citation)
    lower = wilson_lower(w, n)
    exclusion = math.floor(mismatches * lower)
    coverage = equal / (known - exclusion)
    verdict = "PASS" if coverage >= PASS_COVERAGE else "FAIL"
    return (
        f"known={known} equal={equal} mismatches={mismatches} sample={n} engineWrong={w} "
        f"lower={round4(lower)} exclusion={exclusion} coverage={round4(coverage)} verdict={verdict}"
    )


def classes(rows: Sequence[tuple[str, str]]) -> str:
    counts = Counter(cls if citation else LINKED_WRONG for cls, citation in rows)
    verdict = "PASS" if counts[LINKED_WRONG] <= counts[ENGINE_WRONG] else "FAIL"
    return (
        f"engine-wrong={counts[ENGINE_WRONG]} linked-wrong={counts[LINKED_WRONG]} "
        f"both-wrong={counts[BOTH_WRONG]} equivalent={counts[EQUIVALENT]} verdict={verdict}"
    )


def parse_finding(line: str) -> tuple[int, int, str, str, str]:
    match = FINDING.match(line)
    if match is None:
        raise ValueError(f"not a finding line: {line!r}")
    return int(match[1]), int(match[2]), match[3], match[4], match[5]


def parsed(path: Path) -> list[tuple[int, int, str, str, str]]:
    """The file's findings `(line, offset, severity, message, text)`, its `status=` line dropped."""
    lines = path.read_text(encoding="utf-8").splitlines()[1:]
    return [parse_finding(line) for line in lines if line.strip()]


def keys(found: Iterable[tuple[int, int, str, str, str]]) -> Counter:
    """The multiset of findings compared without the line part of `L<line>@<offset>`."""
    return Counter((offset, sev, msg, text) for _, offset, sev, msg, text in found)


def findings(directory: Path) -> tuple[list[str], str]:
    rows: list[tuple] = []
    pairs = visible = hypothesis_only = 0
    for off_path in sorted(directory.glob("*.off.txt")):
        stem = off_path.name[: -len(".off.txt")]
        on_path = directory / f"{stem}.on.txt"
        if not on_path.exists():
            continue
        pairs += 1
        member, _, file = stem.partition("__")
        off, on = parsed(off_path), parsed(on_path)
        shown = file_rows(member, file, off, on)
        if shown:
            visible += 1
            rows.extend(shown)
        elif keys(off) != keys(on):
            hypothesis_only += 1
    return emit_findings(rows), f"files={pairs} visibleFiles={visible} hypothesisOnlyFiles={hypothesis_only} findings={len(rows)}"


def file_rows(member: str, file: str, off: list, on: list) -> list[tuple]:
    off_seen = [f for f in off if f[2] != HYPOTHESIS]
    on_seen = [f for f in on if f[2] != HYPOTHESIS]
    rows: list[tuple] = []
    for side, mine, other in (("ON", on_seen, off_seen), ("OFF", off_seen, on_seen)):
        extra = keys(mine) - keys(other)
        for line, offset, sev, msg, text in mine:
            if extra[(offset, sev, msg, text)] > 0:
                extra[(offset, sev, msg, text)] -= 1
                rows.append((member, file, side, line, offset, sev, msg, text))
    return rows


def emit_findings(rows: list[tuple]) -> list[str]:
    return ["\t".join(str(field) for field in row) for row in sorted(rows)]


def draw(population: Sequence[str], n: int) -> list[str]:
    rows = sorted(population)
    return [f"S{index:02d} {row}" for index, row in enumerate(sample(rows, min(n, len(rows))), start=1)]


def corpus_findings(path: Path) -> Counter:
    payload = json.loads(path.read_text(encoding="utf-8"))
    counts: Counter = Counter()
    for f in payload.get("findings", []):
        counts[(f["rule"], f["path"], f["line"], f["column"], f["message"])] += f.get("count", 1)
    return counts


def corpus(off_dir: Path, on_dir: Path) -> tuple[list[str], str]:
    members = sorted({p.stem for p in off_dir.glob("*.json")} | {p.stem for p in on_dir.glob("*.json")})
    rows: list[tuple] = []
    for member in members:
        off = corpus_findings(off_dir / f"{member}.json") if (off_dir / f"{member}.json").exists() else Counter()
        on = corpus_findings(on_dir / f"{member}.json") if (on_dir / f"{member}.json").exists() else Counter()
        for side, diff in (("OFF", off - on), ("ON", on - off)):
            for key, count in diff.items():
                rows.extend([(member, side, *key)] * count)
    return emit_findings(rows), f"members={len(members)} changed={len(rows)}"


def main(argv: list[str]) -> int:
    command, args = (argv[1], argv[2:]) if len(argv) > 1 else ("", [])
    if command == "findings" and len(args) == 1:
        rows, summary = findings(Path(args[0]))
        Path(args[0], "differing-findings.tsv").write_text("".join(row + "\n" for row in rows), encoding="utf-8")
        print(summary)
    elif command == "draw" and len(args) == 2:
        print("\n".join(draw(Path(args[0]).read_text(encoding="utf-8").splitlines(), int(args[1]))))
    elif command == "exports" and len(args) == 2:
        print(exports(Path(args[0]).read_text(encoding="utf-8").splitlines(), classified(Path(args[1]))))
    elif command == "classes" and len(args) == 1:
        print(classes(classified(Path(args[0]))))
    elif command == "corpus" and len(args) == 2:
        rows, summary = corpus(Path(args[0]), Path(args[1]))
        Path(args[1], "corpus-changes.tsv").write_text("".join(row + "\n" for row in rows), encoding="utf-8")
        print(summary)
    else:
        print(__doc__, file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
