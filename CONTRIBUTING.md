# Contributing to JingZero

Thank you for your interest in contributing to **JingZero**! Before opening an issue, submitting a Pull Request (PR), or
porting the project to another mod loader, please read these binding guidelines carefully. All contributions are subject
to the terms of `LICENSE.md` and `NOTICE.md`.

---

## 1. Core Architectural & Logic Integrity

JingZero is built on a strict, deterministic, off-heap hardware-accelerated architecture (Java 25 Panama FFM,
BepuPhysics Java port, Vulkan 1.4, Intel oneAPI, KTX2, and `miniaudio`).

* **Preserve Core Logic Flow:** Contributions must **never** break, bypass, or alter the fundamental execution flow,
  physics determinism, memory lifecycle (`Arena` / `BufferPool`), or API contracts of JingZero.
* **No Unauthorized Forks / Re-uploads:** Do not modify JingZero's source code and republish it as a separate mod or
  renamed engine. Improvements belong upstream via Pull Requests.

---

## 2. Mod Loader Porting Rules (Fabric, Quilt, etc.)

Porting JingZero to alternative Minecraft mod loaders (such as **Fabric** or **Quilt**) is permitted **only** if all of
the following conditions are met:

1. **Zero Logic Alteration:** Loader-specific entrypoints, mixin hooks, and event adapters may be added, but the core
   engine logic, physics solver behavior, rendering pipeline, and public API semantics must remain **100% identical** to
   the official repository.
2. **Name & Attribution Preservation:** The port must retain the original project name (**JingZero**), all copyright
   headers, `LICENSE.md`, `NOTICE.md`, and prominent attribution to **Chiretallyn**.
3. **Non-Commercial Distribution:** All ports must be distributed completely free of charge and strictly
   non-commercially.

---

## 3. Pull Request (PR) Requirements

Pull Requests are welcomed and will be accepted when they meet the following criteria:

* **Architectural Alignment:** Changes must follow JingZero's existing module boundaries (`jz`, `bepu`, native FFM
  bindings, and third-party wrappers) and coding standards.
* **Zero GC / Performance Discipline:** Hot-path code (physics, rendering, audio DSP, SIMD loops) must avoid unnecessary
  heap allocations and respect off-heap memory safety.
* **Clean & Atomic Commits:** Keep PRs focused on a single bug fix, hardware optimization, or compliant feature
  addition.
* **Contributor License Grant:** By submitting a PR, you confirm that your code is original (or properly licensed) and
  you grant **Chiretallyn** perpetual, royalty-free rights to incorporate and distribute it under `LICENSE.md`.

---

## 4. Issue & Feature Request Policy (Strict)

* **Respect Final Architectural Decisions:** Certain features, API designs, or third-party integrations are
  intentionally excluded or structured in a specific way due to architectural and performance constraints.
* **No Repeated / Duplicate Requests:** Once a feature request or architectural change has been **rejected** by the
  maintainer (**Chiretallyn**), **do not** open new or repeated issues asking for the same change again.
* **Moderation:** Repeatedly opening rejected requests, spamming issues, or attempting to pressure architectural changes
  will result in immediate issue closure and repository bans.

---

**Maintainer & Project Lead:** Chiretallyn