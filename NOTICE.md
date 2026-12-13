# NOTICE

Deep3Run is based on **Aether** (`aether-aiagent/aether`,
<https://github.com/aether-aiagent/aether>), distributed under the MIT
License, Copyright (c) 2026 Sanuu7. The full license text is preserved in
[LICENSE](LICENSE) in this repository, and upstream documentation
(FEATURES.md, docs/, BUILD-PHONE-RU.md, repowiki/) is retained as-is.

Rebranding into Deep3Run (applicationId `com.garickbox.deep3run`,
application label, deep-link scheme addition, release/update endpoints,
CI workflow) and all future ports from the author's **deep2run** project
(`Garickbox/deep2run`, Copyright (c) 2026 Garickbox) are Copyright (c) 2026
Garickbox under the same MIT terms. Ported deep2run components will be
listed here as they land (see PORTING_PLAN.md).

The internal Kotlin package intentionally remains `com.aether.app`:
renaming it would break the Shizuku compatibility service class name,
hardcoded scratch/data paths, and hundreds of fully-qualified references.
User-visible naming (application label, deep links, update releases) is
Deep3Run.
