---
id: "MAINT-72"
title: "72: Custom Plugin Repository"
type: "feature"
status: "todo"
priority: "medium"
parent_id: "MAINT"
folders:
  - "[[features/maint/requirements|maint]]"
---

# MAINT-72: Custom Plugin Repository

## Overview
Lunar is not on the JetBrains Marketplace, so an IDE cannot find it by ID. Installing or updating it means
downloading a release zip and installing it from disk; the IDE never offers an update, a project's
*Required Plugins* (`.idea/externalDependencies.xml`) cannot install it, and a dev container's
`customizations.jetbrains.plugins` cannot list it. The platform's answer is a custom plugin repository: an
`updatePlugins.xml` that names each version's download URL and build range, added once under
*Settings | Plugins | Manage Plugin Repositories*.

## Requirements
| ID | Requirement | Priority | Status | Description |
|---|---|---|---|---|
| MAINT-72-01 | Repository file per release | M | Not Implemented | The release job (`build-plugin.yml`, both `.gitea` and `.github`) publishes an `updatePlugins.xml` naming the release's plugin ID, version, `since-build`/`until-build` and the zip's download URL, at a stable URL that always describes the latest release. |
| MAINT-72-02 | Updates are offered | M | Not Implemented | An IDE with the repository added offers the new version after a tag is released. |
| MAINT-72-03 | Required Plugins installs Lunar | S | Not Implemented | A project whose `.idea/externalDependencies.xml` requires Lunar prompts for and installs it from the repository. |
| MAINT-72-04 | Documented | S | Not Implemented | The README says how to add the repository. |

## Open questions
- Where the stable URL lives: a Gitea release asset under a fixed `latest` tag, the repository's raw file
  on `main`, or a small static host.

## Dependencies
None. Marketplace publishing (`publishPlugin`, dormant) would make this unnecessary for public users but
not for pre-release builds.
