# Contributing to JingZero

Thank you for your interest in contributing to **JingZero**! Please review these architectural and governance rules
carefully before opening an issue or submitting a Pull Request.

---

## 1. Core Architectural & Logic Integrity

* **Preserve Core Logic Flow:** JingZero is engineered around a strict, deterministic runtime pipeline (Java 25 Panama
  FFM, off-heap memory pools, SIMD BepuPhysics v2, Vulkan 1.4 compute/rendering, and native hardware accelerators). Pull
  Requests must **not** alter, bypass, or break the established logic flow or API contracts.
* **Zero-GC & Performance Standards:** Contributions to core runtime paths (`jz`, `bepu`) must avoid unnecessary heap
  allocations, respect off-heap `Arena` / `BufferPool` lifecycles, and maintain parity across supported native backends.
* **Additive & Compliant Changes:** Well-structured additions, bug fixes, and optimizations that strictly follow project
  conventions and respect existing architecture are welcome and will be reviewed for inclusion.

---

## 2. Minecraft Mod Loader Ports (Fabric, Quilt, etc.)

If you are porting JingZero to another Minecraft mod loader (such as Fabric or Quilt):

1. **No Functional Modifications:** The core engine logic, physics/rendering/compute execution flow, and public API
   behavior must remain **100% identical** to the upstream repository. Only loader-specific entrypoints and event hooks
   may be adapted.
2. **Identity & License Preservation:** The project name (**JingZero**), copyright headers, `LICENSE.md`, and
   `NOTICE.md` must remain intact and unmodified.
3. **Non-Commercial Only:** Loader ports may never be monetized, paywalled, or distributed commercially.

---

## 3. External Projects (Outside Minecraft)

* You are free to integrate, adapt, or port JingZero into non-commercial projects outside of the Minecraft ecosystem,
  provided you give clear, prominent attribution to **Chiretallyn** and **JingZero** as specified in `LICENSE.md`
  (Section 2.3 & Section 4).

---

## 4. Issue Tracker & Feature Request Policy

* **Respect Architectural Decisions:** Certain features, paradigms, or third-party integrations (such as GPU-coupled
  gameplay physics or legacy API wrappers) are intentionally excluded by architectural design.
* **No Duplicate / Repeated Requests:** If a feature request or architectural change has already been rejected by the
  maintainer, **do not** open duplicate or repeated issues advocating for the same change. Repeated issues on rejected
  architectural decisions will be closed immediately without further discussion.

---

## 5. Pull Request Checklist

Before submitting a Pull Request, ensure that:

- [ ] Your changes do not alter the core execution flow or break existing API contracts.
- [ ] You have tested your changes against the target Java 25 runtime and native bindings.
- [ ] All new files include the appropriate `Copyright (c) 2026 Chiretallyn` header and comply with `LICENSE.md`.
- [ ] You agree to license your contribution under the terms of `LICENSE.md` (Section 5.2).