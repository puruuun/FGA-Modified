# Agent guide index

Begin with the [shared instructions](../../AGENTS.md). Roles are selected by responsibility. Technical guides follow the files and runtime behaviour involved. Historical assignments and counts describe their original work. Use the current [verification rules](verification.md) for new work.

| Role | Read when |
| --- | --- |
| [Planner](agent-team.md) | Planning, assigning, reviewing, integrating or releasing |
| [Implementation](development.md) | Designing or delivering any code change |
| [Verification](verification.md) | Classifying work, checking guards or verifying a PR |

## Technical routes

- [Automation](automation-scripts.md) covers run scope and lifecycle. For a reader or tap, add [coordinates](coordinates.md), [assets](servers-and-assets.md) and [device safety](devices-and-safety.md).
- For an engine boundary, read [Rust and Android](rust-native.md), [build settings](dependencies.md) and the verification guide.
- For [upstream sync](upstream-sync.md), check shared behaviour, [translations](translations.md), server assets and the release baseline.
- For [versioning and publication](releases-and-versioning.md), check device coverage and the [manual and site](docs-site.md).

Keep active rules in the guide that owns them. Detailed measurements and procedures live in [reference](reference/). Preserve existing identifiers, links and history when moving evidence. Editor-specific files in `.github/instructions/` and `.claude/rules/` should only map paths to these guides. Role and sync procedures are selected by task. Model choices, tool permissions and personal machine settings stay local.
