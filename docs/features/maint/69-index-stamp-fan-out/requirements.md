---
id: "MAINT-69"
title: "69: Index Stamps Invalidate Every Snapshot"
type: "feature"
status: "todo"
priority: "high"
parent_id: "MAINT"
folders:
  - "[[features/maint/requirements|maint]]"
---

# MAINT-69: Index Stamps Invalidate Every Snapshot

## Overview
Every unpinned snapshot's churn dependency includes `LuaSourceChangeTracker.resolutionCount`, the
total of five index modification stamps (`StubUpdatingIndex`, `LuaGlobalAssignmentIndex`,
`LuaCatsTypeNameIndex`, `LuaReceiverMemberIndex`, `LuaMemberFieldIndex`). An edit that changes any
file's index data moves a stamp, and every snapshot in the project is then stale. Local declarations
are stubbed, so adding `local x = …` inside a function body is such an edit.

A whitespace edit changes no index data, which is why the MAINT-60 sweep, which appended `"\n"`,
did not show this. Its edit now inserts `local _ = 0;` in a function body.

The fix replaces the global stamps with a per-key dependency: a snapshot depends on the index keys it
looked up (the resolution keys MAINT-63 already records as absences, plus the keys that answered),
and an edit advances only the keys whose entries changed in the edited file.

## Evidence
MAINT-60 sweep with the body edit, libvirt builder, luals + opensmce + factoryplanner + druid
(316 files), probes applied as temporary edits. Edit misses (over 250 ms or timed out):

| Dependency rule | luals | opensmce | factoryplanner | druid | Misses | Timeouts |
|---|---|---|---|---|---|---|
| As shipped | 21 | 19 | 83 | 24 | 147 | 128 |
| Own file only, stamps kept | 21 | 19 | 83 | 23 | 146 | 130 |
| Stamps dropped | 21 | 21 | 69 | 23 | 134 | 109 |
| Own file only, stamps dropped | 6 | 10 | 22 | 23 | 61 | 5 |

The stamps and the per-source counters each invalidate the dependents on their own, so removing
either alone changes little. This item removes the stamp channel; [[MAINT-67]] removes the
per-source one. Neither reaches the last row without the other.

## Requirements
To be written with the `plan-feature` skill.
