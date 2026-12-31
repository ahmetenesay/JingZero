# JingZero Source-Available License (JZ-SAL v1.1)

**Copyright (c) 2026 Chiretallyn. All rights not expressly granted are reserved.**

---

## 1. Definitions

* **1.1. "Licensor"** means **Chiretallyn**, the original author and sole copyright holder of the Software.
* **1.2. "Software"** means the **JingZero** runtime engine (`jz`), native hardware acceleration bindings, Java Panama
  FFM integration layers, extended BepuPhysics Java port (`bepu`), and all associated source code, shaders, algorithms,
  documentation, and artifacts provided in this repository.
* **1.3. "Minecraft Ecosystem"** means any use, mod, modpack, server, client, or adaptation targeting *Minecraft: Java
  Edition* or its modding loaders (including Forge, NeoForge, Fabric, Quilt, and any other Minecraft mod loader).
* **1.4. "Minecraft Loader Port"** means an adaptation of the Software to run on an alternative Minecraft mod loader
  (such as Fabric or Quilt) without altering the core logic flow, execution pipeline, API contracts, or architectural
  behavior.
* **1.5. "External Project"** means any non-commercial software project, game, engine, or computational application
  operating entirely outside of the Minecraft Ecosystem.
* **1.6. "Commercial Use"** means any use of the Software for direct or indirect commercial advantage, monetary
  compensation, paid game servers, commercial SaaS platforms, paid mods/plugins, or bundling into any revenue-generating
  product or service.

---

## 2. Grant of Limited License

Subject to strict compliance with all terms and conditions of this License, Licensor grants You a worldwide,
non-exclusive, non-transferable, revocable, royalty-free license to:

* **2.1. Source Inspection & Study:** View, audit, benchmark, and analyze the Software for private research, security
  review, and educational comprehension.
* **2.2. Minecraft Ecosystem Use & Loader Porting (Unmodified Core Logic):**
  Use the Software within the Minecraft Ecosystem or create a Minecraft Loader Port (e.g., Fabric, Quilt) strictly on
  the condition that:
    1. The original source code, core logic flow, physics/rendering/compute behavior, and API semantics remain
       completely unaltered (other than minimal loader-entrypoint glue required by the target mod loader);
    2. The original project name (**"JingZero"**), copyright notices, `NOTICE.md`, and this License are preserved
       intact; and
    3. The distribution is strictly non-commercial.
* **2.3. Non-Commercial Integration & Porting in External Projects (With Full Attribution):**
  Integrate, adapt, or port the Software into non-commercial External Projects (outside of the Minecraft Ecosystem),
  provided that:
    1. Full and prominent attribution to **Chiretallyn** and the **JingZero** engine is displayed in both source headers
       and user-facing credits/documentation;
    2. The External Project is strictly non-commercial; and
    3. Any redistributed source files retain original copyright notices and a copy of `NOTICE.md`.
* **2.4. Upstream Contributions:** Fork the repository solely to develop and submit Pull Requests back to the official
  JingZero repository in accordance with `CONTRIBUTING.md`.

---

## 3. Strict Restrictions

Without prior explicit written consent from the Licensor, You shall **NOT**:

* **3.1. Commercial Exploitation:** Use, sell, rent, lease, sublicense, host, or distribute the Software, any Minecraft
  Loader Port, or any External Project derivative for any Commercial Use.
* **3.2. Modified Redistribution Within Minecraft:** Modify, patch, repackage, or rebrand the Software's source code or
  compiled binaries and redistribute or publish them as a modified Minecraft mod, fork, or alternative distribution
  within the Minecraft Ecosystem.
* **3.3. Removal of Notices:** Remove, obscure, or alter any copyright headers, trademark notices, `LICENSE.md`, or
  `NOTICE.md` attributions.

---

## 4. Trademarks & Attribution

**"JingZero"** and **"Chiretallyn"**, alongside all associated logos, icons, and visual trade dress, are proprietary
marks of the Licensor.

* For any **Minecraft Loader Port**, the original name **"JingZero"** must be preserved and accompanied by:
  > *"JingZero — Original Engine & Architecture by Chiretallyn."*
* For any **External Project** integration or port, the following attribution must be clearly displayed:
  > *"Powered by / Ported from JingZero — Original Architecture by Chiretallyn."*

---

## 5. Contributions & Governance

* **5.1. Pull Request Acceptance:** Pull Requests are accepted only if they comply strictly with `CONTRIBUTING.md` and
  preserve the project's original logic flow, architectural boundaries, and performance standards.
* **5.2. Contribution License Grant:** By submitting a Pull Request or patch, You irrevocably grant Licensor a
  perpetual, worldwide, non-exclusive, royalty-free, transferable, and sublicensable license to incorporate, modify,
  compile, and distribute Your contribution under this License or any future license chosen by Licensor.
* **5.3. Architectural Finality:** Architectural decisions made by the Licensor are final. Repeatedly opening duplicate
  issues or re-requesting features/changes already rejected on architectural grounds is strictly prohibited.

---

## 6. Third-Party Components

Portions of this Software incorporate, port, or interface with third-party open-source libraries and proprietary vendor
SDKs as detailed in `NOTICE.md`. Those components remain governed by their respective third-party licenses. Nothing in
this License restricts, supersedes, or diminishes any rights granted under those respective third-party licenses (such
as LGPLv3, Apache-2.0, MIT, BSD, or zlib) with respect to those third-party components.

---

## 7. Termination

Any breach of Sections 2, 3, 4, or 5 automatically and immediately terminates all rights granted to You under this
License. Upon termination, You must immediately cease all use and destroy all copies of the Software in Your possession.

---

## 8. Disclaimer of Warranty & Limitation of Liability

THE SOFTWARE IS PROVIDED **"AS IS"**, WITHOUT WARRANTY OF ANY KIND, EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO THE
WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE, AND NONINFRINGEMENT. IN NO EVENT SHALL THE LICENSOR BE
LIABLE FOR ANY CLAIM, DAMAGES, OR OTHER LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT, OR OTHERWISE, ARISING FROM,
OUT OF, OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE SOFTWARE.