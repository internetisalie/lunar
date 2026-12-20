---
id: "MAINT-74"
title: "74: Rockspec Discovery Reruns on Every Edit"
type: "feature"
status: "todo"
priority: "medium"
parent_id: "MAINT"
folders:
  - "[[features/maint/requirements|maint]]"
---

# MAINT-74: Rockspec Discovery Reruns on Every Edit

## Overview
`LuaRockspecDiscoveryService`'s cache depends on `PsiModificationTracker`, so every PSI change re-enumerates rockspecs; it is a measurable share of edit visit time (MAINT-68 risks Gap 2.2).

Goal (v0.21.24): every type-corpus file's snapshot builds in under 250 ms, cold and after an edit.

## Requirements
To be written with the `plan-feature` skill, profile and prototype first.
