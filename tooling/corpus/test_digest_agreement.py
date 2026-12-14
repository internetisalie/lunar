"""TYPE-25-05 Phase 5: digest_agreement.py."""
import io
import json
import unittest

from digest_agreement import agreement


def row(member: str, file: str, digest: int, status: str = "ok") -> str:
    return json.dumps({"member": member, "file": file, "coldStatus": status, "digest": digest})


OFF = "\n".join([
    row("m1", "init.lua", 1),
    row("m1", "a.lua", 2),
    row("m2", "init.lua", 3),
    row("m2", "b.lua", 4),
]) + "\n"

ON = "\n".join([
    row("m1", "init.lua", 1),
    row("m1", "a.lua", 5),
    row("m2", "init.lua", 3),
    row("m2", "b.lua", 4, status="exception:x"),
]) + "\n"


class DigestAgreementTest(unittest.TestCase):
    def setUp(self) -> None:
        self.lines = agreement(io.StringIO(OFF), io.StringIO(ON))

    def test_counts(self) -> None:
        self.assertEqual(self.lines[0], "compared=3 equal=2 share=0.6667")

    def test_differs(self) -> None:
        self.assertEqual([line for line in self.lines if line.startswith("differs ")], ["differs m1 a.lua"])

    def test_sample(self) -> None:
        self.assertEqual([line for line in self.lines if line.startswith("sample ")], ["sample m1 a.lua"])


if __name__ == "__main__":
    unittest.main()
