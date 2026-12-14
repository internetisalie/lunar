#!/usr/bin/env python3
"""Findings agreement between two MAINT-60 sweeps (TYPE-25-05 Phase 5, TYPE-25 design 4.2).

`digest_agreement.py <off.jsonl> <on.jsonl>` pairs the two sweeps' rows by `(member, file)` where both
`coldStatus` are `ok`, and prints `compared=<n> equal=<e> share=<e/n>`, then `differs <member> <file>`
for each pair whose errors `digest` differs, sorted, then `sample <member> <file>` for each of
`random.Random(25).sample(differs, min(10, len(differs)))` over that sorted list. The sample feeds a
trace, not an estimate, so Python's generator is enough; DR-11's samples stay on `java.util.Random(25)`.
"""
from __future__ import annotations

import json
import random
import sys
from typing import Iterable

SEED = 25
SAMPLE_SIZE = 10
OK = "ok"


def ok_digests(lines: Iterable[str]) -> dict[tuple[str, str], int]:
    rows = (json.loads(line) for line in lines if line.strip())
    return {(row["member"], row["file"]): row["digest"] for row in rows if row["coldStatus"] == OK}


def agreement(off_lines: Iterable[str], on_lines: Iterable[str]) -> list[str]:
    off = ok_digests(off_lines)
    on = ok_digests(on_lines)
    paired = sorted(off.keys() & on.keys())
    differs = [key for key in paired if off[key] != on[key]]
    compared = len(paired)
    equal = compared - len(differs)
    share = equal / compared if compared else 0.0
    sampled = random.Random(SEED).sample(differs, min(SAMPLE_SIZE, len(differs)))
    return (
        [f"compared={compared} equal={equal} share={share:.4f}"]
        + [f"differs {member} {file}" for member, file in differs]
        + [f"sample {member} {file}" for member, file in sampled]
    )


def main(argv: list[str]) -> int:
    if len(argv) != 3:
        print("usage: digest_agreement.py <off.jsonl> <on.jsonl>", file=sys.stderr)
        return 2
    with open(argv[1], encoding="utf-8") as off, open(argv[2], encoding="utf-8") as on:
        print("\n".join(agreement(off, on)))
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
