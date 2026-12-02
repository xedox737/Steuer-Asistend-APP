---
name: immopilot-workflow
description: Route ImmoPilot development tasks by risk, select only relevant specialists and engineering methods, and verify completion without redundant context or tests. Use for nontrivial implementation, debugging, refactoring, or coordinating agents.
---

# ImmoPilot workflow

1. Read AGENTS.md; verify base SHA, branch and working status. Identify scope and authorized actions.
2. Select FAST, STANDARD or CRITICAL per AGENTS.md. Read docs/ENGINEERING_SYSTEM.md only for details needed for this task.
3. Search symbols and callers; open relevant source/test ranges. Use existing tools and skills, not duplicate methods.
4. Bugs: reproduce, RED/GREEN regression, minimal fix. Features: acceptance criteria and vertical slices. Refactoring: preserve behavior, interfaces, diagnostics and data.
5. For CRITICAL add domain-specific safety review and required regression evidence; independent reviewer if available. Parallelize only independent work. Do not invent subagents or model-routing capability.
6. Apply docs/VERIFY_CHANGES.md, record exact SHA/test outcomes and limitations. Do not skip required tests. Stop when acceptance is proven; compact handoff only if needed.
