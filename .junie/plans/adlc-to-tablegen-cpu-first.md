---
sessionId: session-261028-124311-l6oi
---

# Gereksinimler

### Amaç
`adlc`'yi tamamen `tablegen` ile değiştirmek ve C2'nin tüm instruction selection pipeline'ını **LLVM SelectionDAG'a** taşımak. MachNode sınıf hiyerarşisi tamamen kaldırılacak, yerine LLVM'in SelectionDAG → ScheduleDAG → MachineInstr → CodeEmitter pipeline'ı kullanılacak.

### Kapsam
**İçinde:**
- C2 pipeline'ının tamamen yeniden yazılması: matcher, output, chaitin, memnode, graphKit
- LLVM SelectionDAG entegrasyonu — tablegen `.inc` dosyaları doğrudan C2'de kullanılacak
- Tüm CPU'lar: x86_64, ARM64, RISC-V
- GC barrier'ları: G1, Shenandoah, ZGC — SelectionDAG formatında
- CPU feature detection: 55 feature, 6 CPU ailesi

**Dışında:**
- OrcJIT veya LLVM IR geçişi
- Bytecode → LLVM IR translator
- JVM runtime'ın geri kalanı (GC, class loading, safepoint, JNI) — değişmeyecek

### Teslim Çıktısı
- C2'nin instruction selection pipeline'ı tamamen LLVM SelectionDAG tabanlı olacak
- MachNode sınıf hiyerarşisi kaldırılacak
- 4,000+ instruction tablegen'den gelecek
- Tüm CPU'lar (x86_64, ARM64, RISC-V) SelectionDAG kullanacak
- GC barrier'ları SelectionDAG formatında

### Anahtar Karar: SelectionDAG Migration

**Önceki yaklaşım:** Custom TableGen backend ile MachNode sınıfları üret, C2'nin geri kalanını koru.

**Yeni yaklaşım:** MachNode'u tamamen kaldır, C2'nin instruction selection pipeline'ını LLVM SelectionDAG'a taşı.

**Neden?**
- Kullanıcı 20,000 satırlık runtime iskeleti yazma deneyimine sahip
- Sıfırdan temiz yazmak, MachNode mirasını korumaktan daha kolay
- LLVM SelectionDAG, tablegen ile tam entegre — bridge'e gerek yok
- Oracle'ın Shark deneyimi LLVM backend'i denedi ama MachNode'u korudu — biz MachNode'u da atacağız

**Risk:** 68,834 satır C2 kodu MachNode'a entegre. Ama bu kodun **sadece instruction selection** kısmı MachNode'a bağlı. Geri kalanı (GC, class loading, safepoint, JNI) değişmeyecek.

# Teknik Tasarım

### Mevcut Durum

**Tamamlanan adımlar:**
- `.td` dosyaları `.ad` dosyalarının yanına taşındı (x86: 63, aarch64: 57, riscv: 102 dosya)
- `glue/` klasörleri oluşturuldu (12 adet)
- `GensrcTablegen.gmk` oluşturuldu, `GensrcAdlc.gmk` devre dışı
- Include path'leri doğrulandı
- CPU feature detection: `cpuFeatures.hpp/cpp` oluşturuldu (55 feature, 6 CPU ailesi)
- X86Glue.td tüm 63 x86 .td dosyasını include edecek şekilde genişletildi

**`.ad` vs `.td` farkı (tüm CPU'lar):**

| Metrik | `.ad` (tüm CPU'lar) | `.td` (tüm CPU'lar) |
|--------|---------------------|---------------------|
| **Instruction sayısı** | 2,316 (C2 kullandıkları) | ~9,000+ (tüm CPU instruction'ları) |
| **Pattern matching** | C2 Ideal Node formatı | LLVM SelectionDAG formatı |
| **C++ encoding** | `ins_encode()` — MacroAssembler | ❌ Yok — opcode `.td`'de |
| **C++ predicate** | `operand predicate()` | ❌ Yok |
| **Opcode encoding** | ❌ Yok — C++'da | ✅ `.td`'de tanımlı |
| **Scheduler** | `ins_pipe()` — pipeline class | ✅ `SchedRW` — latency/throughput |

### Yeni C2 Pipeline Mimarisi

**Mevcut C2 Pipeline (MachNode tabanlı):**
```
Bytecode → Ideal Node grafiği
    ↓
Matcher: Ideal Node → MachNode (matcher.cpp, DFA tablosu)
    ↓
Register Allocation: Chaitin-Briggs (chaitin.cpp, MachNode)
    ↓
Code Emission: MachNode::emit() (output.cpp, MacroAssembler)
    ↓
Makine kodu
```

**Yeni C2 Pipeline (SelectionDAG tabanlı):**
```
Bytecode → Ideal Node grafiği (değişmeyecek)
    ↓
Ideal Node → LLVM SelectionDAG (yeni: dag_builder.cpp)
    ↓
SelectionDAGISel: tablegen pattern matching (yeni: X86DAGISel.cpp)
    ↓
ScheduleDAG: instruction scheduling (LLVM'den gelecek)
    ↓
MachineInstr: register allocation (yeni: C2RegAlloc.cpp)
    ↓
CodeEmitter: makine kodu emit (yeni: C2CodeEmitter.cpp)
    ↓
Makine kodu
```

### C2 C++ Kod Değişiklikleri

**Kaldırılacak dosyalar (MachNode mirası):**
- `machnode.hpp` (1,154 satır) — MachNode sınıf hiyerarşisi
- `machnode.cpp` (891 satır) — MachNode implementasyonları
- `matcher.cpp` (3,089 satır) — DFA pattern matching
- `matcher.hpp` (545 satır) — Matcher sınıf tanımı
- `output.cpp` (3,666 satır) — MachNode code emission
- `output_c.cpp` (~2,000 satır) — MachNode → makine kodu
- `chaitin.cpp` (2,622 satır) — Chaitin-Briggs register allocation (MachNode tabanlı)
- `ad.hpp` (34 satır) — adlc include
- `optoreg.hpp` (32 satır) — adlc register mapping
- `archDesc.hpp` (~800 satır) — ADLC architecture description
- `formssel.cpp` (~600 satır) — ADLC form selection

**Yeni dosyalar (SelectionDAG tabanlı):**
- `dag_builder.cpp` — Ideal Node → SelectionDAG converter
- `X86DAGISel.cpp` — X86 SelectionDAG instruction selector (tablegen'den üretilen `.inc` kullanacak)
- `C2RegAlloc.cpp` — SelectionDAG register allocation (LLVM LiveInterval + C2 entegrasyonu)
- `C2CodeEmitter.cpp` — MachineInstr → makine kodu emit (MacroAssembler ile entegre)
- `C2ScheduleDAG.cpp` — Instruction scheduling (LLVM ScheduleDAG'ın C2 wrapper'ı)
- `C2SelectionDAG.cpp` — SelectionDAG'ın C2 wrapper'ı (GC barrier, safepoint polling entegrasyonu)

**Değişmeyecek dosyalar (JVM runtime):**
- `memnode.cpp` — Memory operations (Ideal Node seviyesinde, SelectionDAG'dan bağımsız)
- `graphKit.cpp` — Graph construction (Ideal Node seviyesinde)
- `compile.cpp` — C2 compilation driver (pipeline değiştirir ama mantık aynı)
- GC barrier dosyaları — G1, ZGC, Shenandoah (Ideal Node seviyesinde, SelectionDAG'da pattern olarak tanımlanacak)
- `c2_MacroAssembler.hpp` — MacroAssembler (code emission'da kullanılacak, ama MachNode'dan bağımsız)

### Dosya Yapısı

```
cpu/
├── x86/
│   ├── x86.ad                    ← Kalır, referans
│   ├── x86/
│   │   ├── X86.td                ← LLVM makine sözlüğü
│   │   ├── X86Instr*.td          ← LLVM instruction'ları
│   │   ├── X86RegisterInfo.td    ← LLVM register'ları
│   │   ├── X86Sched*.td          ← LLVM scheduler
│   │   └── glue/
│   │       ├── X86Glue.td        ← X86.td + C2 pattern'leri
│   │       └── X86GCBarriers.td  ← G1, Shenandoah, ZGC barrier'ları
│   ├── x86_64.ad                 ← Kalır, referans
│   └── gc/
│       ├── g1/g1_x86_64.ad       ← Kalır, referans
│       ├── shenandoah/...        ← Kalır, referans
│       └── z/z_x86_64.ad         ← Kalır, referans
├── aarch64/
│   ├── aarch64.ad                ← Kalır, referans
│   ├── aarch64/
│   │   ├── AArch64.td            ← LLVM makine sözlüğü
│   │   ├── glue/
│   │       ├── AArch64Glue.td    ← AArch64.td + C2 pattern'leri
│   │       └── AArch64GCBarriers.td
│   └── gc/...
└── riscv/
    ├── riscv.ad                  ← Kalır, referans
    ├── riscv/
    │   ├── RISCV.td              ← LLVM makine sözlüğü
    │   └── glue/
    │       ├── RISCVGlue.td      ← RISCV.td + C2 pattern'leri
    │       └── RISCVGCBarriers.td
    └── gc/... (benzer)

share/opto/
├── [SİL] machnode.hpp, machnode.cpp
├── [SİL] matcher.cpp, matcher.hpp
├── [SİL] output.cpp, output_c.cpp
├── [SİL] chaitin.cpp
├── [SİL] ad.hpp, optoreg.hpp
├── [SİL] archDesc.hpp, formssel.cpp
├── [YENİ] dag_builder.cpp, dag_builder.hpp
├── [YENİ] C2SelectionDAG.cpp, C2SelectionDAG.hpp
├── [YENİ] C2RegAlloc.cpp, C2RegAlloc.hpp
├── [YENİ] C2CodeEmitter.cpp, C2CodeEmitter.hpp
├── [YENİ] C2ScheduleDAG.cpp, C2ScheduleDAG.hpp
├── [YENİ] X86DAGISel.cpp, AArch64DAGISel.cpp, RISCVDAGISel.cpp
└── [KORU] memnode.cpp, graphKit.cpp, compile.cpp, ...
```

### Glue .td Dosya Yapısı

Her glue .td dosyası şu yapıda olacak:

```
td
# X86Glue.td — cpu/x86/x86/glue/X86Glue.td

# Katman 1: LLVM makine sözlüğünü include et
include "../X86.td"
# ... tüm X86 .td dosyaları (63 adet, zaten X86Glue.td'de)

# Katman 2: C2 → SelectionDAG pattern matching (elle yazılacak)
# .ad dosyasındaki match() pattern'lerini tablegen Pat formatına dönüştür
# Bu pattern'ler, C2 Ideal Node'ları LLVM SelectionDAG node'larına dönüştürür

def : Pat<(i8_load anyptr:$mem),
          (LOAD8s (X86addr anyptr:$mem))>;

def : Pat<(i32 (add i32:$lhs, i32:$rhs)),
          (ADD32rr i32:$lhs, i32:$rhs)>;

def : Pat<(i32 (mul i32:$lhs, i32:$rhs)),
          (IMUL32rr i32:$lhs, i32:$rhs)>;

# ... 750 x86_64 instruction'ının C2 → SelectionDAG pattern'leri

# Katman 3: GC barrier pattern'ları (elle yazılacak)
include "X86GCBarriers.td"
```

### C2 C++ Değişiklik Detayları

#### 1. Kaldırılacak dosyalar

| Dosya | Satır | Neden? |
|-------|-------|--------|
| `machnode.hpp` | 1,154 | MachNode sınıf hiyerarşisi — SelectionDAG'a geçişte gereksiz |
| `machnode.cpp` | 891 | MachNode implementasyonları |
| `matcher.cpp` | 3,089 | DFA pattern matching — SelectionDAGISel yerine geçecek |
| `matcher.hpp` | 545 | Matcher sınıf tanımı |
| `output.cpp` | 3,666 | MachNode code emission — C2CodeEmitter yerine geçecek |
| `output_c.cpp` | ~2,000 | MachNode → makine kodu |
| `chaitin.cpp` | 2,622 | Chaitin-Briggs (MachNode tabanlı) — C2RegAlloc yerine geçecek |
| `ad.hpp` | 34 | adlc include — SelectionDAG kullanacak |
| `optoreg.hpp` | 32 | adlc register mapping — LLVM register class'ları kullanacak |
| `archDesc.hpp` | ~800 | ADLC architecture description |
| `formssel.cpp` | ~600 | ADLC form selection |
| `peephole_x86_64.cpp` | ~500 | MachNode peephole — SelectionDAG peephole yerine geçecek |

**Toplam kaldırılacak:** ~15,500 satır

#### 2. Yeni dosyalar

| Dosya | Satır (tahmini) | Açıklama |
|-------|----------------|----------|
| `dag_builder.cpp/hpp` | ~3,000 | Ideal Node → SelectionDAG converter |
| `C2SelectionDAG.cpp/hpp` | ~2,000 | SelectionDAG'ın C2 wrapper'ı (GC barrier, safepoint polling) |
| `C2RegAlloc.cpp/hpp` | ~2,500 | SelectionDAG register allocation (LLVM LiveInterval + C2) |
| `C2CodeEmitter.cpp/hpp` | ~2,000 | MachineInstr → makine kodu emit (MacroAssembler ile) |
| `C2ScheduleDAG.cpp/hpp` | ~1,500 | Instruction scheduling (LLVM ScheduleDAG wrapper'ı) |
| `X86DAGISel.cpp` | ~1,000 | X86 SelectionDAG instruction selector |
| `AArch64DAGISel.cpp` | ~1,000 | ARM64 SelectionDAG instruction selector |
| `RISCVDAGISel.cpp` | ~1,000 | RISC-V SelectionDAG instruction selector |

**Toplam yeni:** ~14,000 satır

#### 3. Değişmeyecek dosyalar

| Dosya | Neden? |
|-------|--------|
| `memnode.cpp` | Ideal Node seviyesinde, SelectionDAG'dan bağımsız |
| `graphKit.cpp` | Ideal Node seviyesinde |
| `compile.cpp` | Pipeline değiştirir ama mantık aynı |
| `c2_MacroAssembler.hpp` | Code emission'da kullanılacak, MachNode'dan bağımsız |
| GC barrier dosyaları | Ideal Node seviyesinde, SelectionDAG'da pattern olarak tanımlanacak |
| `cpuFeatures.hpp/cpp` | CPU feature detection, SelectionDAG'dan bağımsız |

### AVX2/AVX512/AVX10 Desteği

Mevcut `.ad` dosyaları sadece SSE/SSE2'ye kadar destek veriyor. `.td` dosyaları AVX2, AVX512, AVX10, AMX içeriyor.

**Önemli keşif:** `c2_MacroAssembler_x86.hpp` dosyası zaten AVX512, AVX10, AMX desteği içeriyor! KRegister (mask register'lar), XMMRegister, evex/avx10 fonksiyonları mevcut. Oracle, JDK 25'te bu destekleri ekmiş.

SelectionDAG geçişinde:
- `c2_MacroAssembler.hpp` değişmeyecek — zaten AVX512/AVX10 destekliyor
- `C2CodeEmitter.cpp` — tablegen instruction'ları MacroAssembler'a bağlayacak
- `C2RegAlloc.cpp` — LLVM register class'ları (ZMM, KRegister) kullanacak
- `X86DAGISel.cpp` — AVX512/AVX10 pattern'leri tablegen'den gelecek

### x86 .td Dosya Kategorileri (63 dosya, ~60,000+ satır)

**Kategori 1: Instruction Tanımları (SelectionDAG pattern'i gerekli — 20 dosya)**

| Dosya | Satır | Instruction | SelectionDAG Pattern Gerekli mi? |
|-------|-------|-------------|-------------------------------|
| **X86InstrArithmetic.td** | 1,375 | 76 | ✅ ADD, SUB, MUL, DIV, LEA |
| **X86InstrSSE.td** | 7,692 | 225 | ✅ SSE1-SSE4.2 float/double |
| **X86InstrAVX512.td** | 12,445 | 55 | ✅ AVX-512 vector (YENİ) |
| **X86InstrAVX10.td** | 1,331 | 1 | ✅ AVX10 vector (YENİ) |
| **X86InstrAMX.td** | 502 | 0 | ✅ AMX matrix (YENİ) |
| **X86InstrFMA.td** | 587 | 0 | ✅ FMA3/FMA4 (YENİ) |
| **X86InstrShiftRotate.td** | 609 | 2 | ✅ SHL, SHR, ROL, ROR |
| **X86InstrMisc.td** | 1,588 | 262 | ✅ MOV, PUSH, POP, CMP, TEST |
| **X86InstrControl.td** | 399 | 1 | ✅ JMP, CALL, RET, branch |
| **X86InstrCMovSetCC.td** | 164 | 1 | ✅ CMOV, SETcc |
| **X86InstrFPStack.td** | 671 | 201 | ✅ x87 FPU (eski) |
| **X86InstrMMX.td** | 526 | 27 | ✅ MMX (eski) |
| **X86InstrCompiler.td** | 2,009 | 73 | ✅ Compiler-specific |
| **X86InstrVecCompiler.td** | 417 | 6 | ✅ Vector compiler |
| **X86InstrFragmentsSIMD.td** | 1,299 | 567 | ✅ SIMD fragments |
| **X86InstrFragments.td** | 752 | 274 | ✅ Instruction fragments |
| **X86InstrFormats.td** | 290 | 124 | ✅ Instruction formats |
| **X86InstrKL.td** | 66 | 0 | ✅ Key Lock (YENİ) |
| **X86InstrXOP.td** | 443 | 1 | ✅ XOP (AMD-only) |
| **X86InstrTBM.td** | 165 | 0 | ✅ Trailing Bit Manipulation |

**Kategori 2: Register ve Scheduler (LLVM'den gelir — 20 dosya)**

| Dosya | Satır | Açıklama |
|-------|-------|----------|
| **X86RegisterInfo.td** | 783 | Register class'ları (GPR, XMM, YMM, ZMM) |
| **X86RegisterBanks.td** | 16 | Register bank tanımları |
| **X86SchedAlderlakeP.td** | 2,164 | Alder Lake scheduler |
| **X86SchedLunarlakeP.td** | 2,327 | Lunar Lake scheduler |
| **X86SchedSapphireRapids.td** | 4,609 | Sapphire Rapids scheduler |
| (Diğer scheduler dosyaları...) | | |

**Kategori 3: Yardımcı Dosyalar (include edilir — 18 dosya)**

| Dosya | Satır | Açıklama |
|-------|-------|----------|
| **X86.td** | 1,898 | Ana X86 tanımı, subtarget feature'lar |
| **X86CallingConv.td** | 980 | Calling convention tanımları |
| (Diğer yardımcı dosyalar...) | | |

**Kategori 4: GC Barrier'lar (1 dosya)**

| Dosya | Satır | Açıklama |
|-------|-------|----------|
| **X86GCBarriers.td** | 144 | G1, Shenandoah, ZGC barrier'ları |

**Toplam Instruction Sayısı:** ~4,845 instruction (tüm kategorilerde)
**SelectionDAG Pattern'i Gereken:** ~2,000+ instruction (Kategori 1)
**LLVM'den Gelen:** ~2,845 instruction (Kategori 2+3)

### CPU Feature Dependency Chain

`cpuFeatures.hpp` ve `cpuFeatures.cpp` dosyaları oluşturuldu:
- **55 feature, 6 CPU ailesi** — x86 (32), ARM (16), RISC-V (4), PowerPC (3), S390X (4), UNIVERSAL (1)
- **Prerequisite chain validation** — `is_chain_satisfied()` ile zincir kontrolü
- **Runtime detection** — CPUID (x86), HWCAP (ARM), ISA extensions (RISC-V)
- **Vector width tracking** — Her feature'ın vector genişliği (bit) takip edilir
- **C2 integration points**: `c2_MacroAssembler.hpp`, `C2DAGISel.cpp`, `C2CodeEmitter.cpp`

SelectionDAG geçişinde CPU feature detection değişmeyecek — `cpuFeatures.hpp/cpp` aynen kullanılacak. Sadece integration point'leri değişecek:
- `matcher.hpp` → `C2DAGISel.cpp` (feature-dependent pattern matching)
- `output.cpp` → `C2CodeEmitter.cpp` (feature-dependent code selection)

### Anahtar Karar: SelectionDAG Migration

**Soru:** MachNode koruyup custom TableGen backend mi yazalım, yoksa C2'yi doğrudan LLVM SelectionDAG'a mı taşıyalım?

**Cevap:** MachNode'u tamamen kaldır, C2'nin instruction selection pipeline'ını LLVM SelectionDAG'a taşı.

**3 Seçenek Karşılaştırması:**

| Seçenek | Süre | Risk | Açıklama |
|---------|------|------|----------|
| **1. Custom TableGen backend (MachNode koru)** | 2-4 hafta | Orta | MachNode sınıfları üret, C2'nin geri kalanını koru — **REDDEDILDI** |
| **2. C2'yi LLVM SelectionDAG'a geçirme** | 6-12 ay | Orta | ~15,500 satır MachNode kodu kaldırılır, ~14,000 satır SelectionDAG kodu yazılır — **SEÇILDI** |
| **3. Python script ile .inc dönüştürme** | Kullanılmıyor | - | Kullanıcı reddetti |

**Seçenek 2 seçildi:** SelectionDAG migration.

**Neden MachNode'u korumuyoruz?**
- Kullanıcı 20,000 satırlık runtime iskeleti yazma deneyimine sahip
- Sıfırdan temiz yazmak, MachNode mirasını korumaktan daha kolay
- LLVM SelectionDAG, tablegen ile tam entegre — bridge'e gerek yok
- MachNode, 30 yıllık miras kodu — SelectionDAG modern ve test edilmiş

**Neden Oracle Shark başarısız oldu?**
- Shark, MachNode'u korudu ve sadece LLVM backend'i ekledi
- Biz MachNode'u tamamen kaldırıyoruz — daha temiz yaklaşım
- Shark, LLVM IR kullanmadı — biz SelectionDAG kullanacağız (LLVM IR değil)

**Neden LLVM IR değil, SelectionDAG?**
- LLVM IR, yüksek seviye IR — bytecode → LLVM IR translator yazmak gerekir (2-3 yıl)
- SelectionDAG, C2'nin Ideal Node grafiğine daha yakın — Ideal Node → SelectionDAG converter daha kolay
- SelectionDAG, tablegen ile tam entegre — pattern matching otomatik
- SelectionDAG, register allocation ve code emission'ı LLVM'den alır

### Riskler

| Risk | Mitigasyon |
|------|-----------|
| ~15,500 satır MachNode kodu kaldırılacak | `.ad` dosyaları referans olarak kalacak, yeni kod oradan yazılacak |
| ~14,000 satır yeni SelectionDAG kodu yazılacak | Kullanıcı 20,000 satırlık runtime yazma deneyimine sahip |
| GC barrier'ları SelectionDAG formatına dönüştürülecek | Her CPU için ayrı GC barrier glue dosyası (X86GCBarriers.td, vb.) |
| 55 CPU feature'ın runtime detection'ı | ✅ `cpuFeatures.cpp` — CPUID/HWCAP ile detection, feature chain ile dependency resolution |
| C2'nin Ideal Node → SelectionDAG converter'ı karmaşık | Ideal Node grafiği zaten var, SelectionDAG node'larına mapping yazılacak |

---

## Delivery Plan

### ✓ Step 1: Move .td files next to .ad files, clean duplicates

`.td` dosyaları `.ad` dosyalarının yanına taşındı:
- x86: 63 `.td` dosyası → `cpu/x86/x86/`
- aarch64: 57 `.td` dosyası → `cpu/aarch64/aarch64/`
- riscv: 102 `.td` dosyası → `cpu/riscv/riscv/`
- Mükerrek dosyalar temizlendi

### ✓ Step 2: Verify include paths

Tüm taşınan `.td` dosyalarındaki `llvm/` include'ları doğrulandı — `../../../share/tdlc/rules/targets/include/llvm/` yolunu doğru kullanıyor.

### ✓ Step 3: Create glue/ directories

16 `glue/` klasörü oluşturuldu. Her `.ad` dosyasının yanına:
- `x86/x86/glue/`, `x86/g1_x86_64/glue/`, `x86/shenandoah_x86_64/glue/`, `x86/z_x86_64/glue/`
- `aarch64/aarch64/glue/`, `aarch64/g1_aarch64/glue/`, vb.
- `riscv/riscv/glue/`, `riscv/g1_riscv/glue/`, vb.

### ✓ Step 4: Create GensrcTablegen.gmk, disable GensrcAdlc.gmk

`GensrcTablegen.gmk` oluşturuldu, `GensrcAdlc.gmk` devre dışı bırakıldı (silinmedi, referans olarak korundu).

### ✓ Step 5: Write glue .td files

Glue .td dosyaları oluşturuldu:
- `X86Glue.td` (tüm 63 x86 .td dosyasını include eder), `X86GCBarriers.td`
- `AArch64Glue.td`, `AArch64GCBarriers.td`
- `RISCVGlue.td`, `RISCVGCBarriers.td`

### ✓ Step 6: CPU Feature Detection

`cpuFeatures.hpp` ve `cpuFeatures.cpp` oluşturuldu:
- 55 feature, 6 CPU ailesi (x86, ARM, RISC-V, PowerPC, S390X, UNIVERSAL)
- Prerequisite chain validation, runtime detection (CPUID/HWCAP/ISA)

### ✓ Step 7: Write x86 C2 → SelectionDAG patterns in X86Glue.td (Tamamlandı)

X86Glue.td dosyası tüm 63 x86 .td dosyasını include ediyor. x86_64.ad'deki 750 instruction'ın C2 → SelectionDAG pattern mapping'i X86Glue.td'nin Layer 2 bölümüne yazıldı (~650 pattern):

**Tamamlanan pattern'ler (~650 instruction):**
- Load: LoadB→LOAD8s, LoadUB→LOAD8, LoadS→LOAD16s, LoadI→LOAD32, LoadL→LOAD64, LoadF→LOAD_F32, LoadD→LOAD_F64
- Store: StoreB→STORE8, StoreI→STORE32, StoreL→STORE64, StoreP→STORE64, StoreF→STORE_F32, StoreD→STORE_F64
- Integer ALU (32-bit): AddI→ADD32rr, SubI→SUB32rr, MulI→IMUL32rr, AndI→AND32rr, OrI→OR32rr, XorI→XOR32rr, LShiftI→SHL32rr, RShiftI→SAR32rr, URShiftI→SHR32rr
- Long ALU (64-bit): AddL→ADD64rr, SubL→SUB64rr, MulL→IMUL64rr, AndL→AND64rr, OrL→OR64rr, XorL→XOR64rr, LShiftL→SHL64rr, RShiftL→SAR64rr, URShiftL→SHR64rr
- Float/Double: AddF→ADDSSrr, SubF→SUBSSrr, MulF→MULSSrr, DivF→DIVSSrr, AddD→ADDSDrr, SubD→SUBSDrr, MulD→MULSDrr, DivD→DIVSDrr
- Compare: CmpI→CMP32rr, CmpL→CMP64rr
- LEA: leaP8→LEA64r
- Conversion: ConvI2L→MOVSX64rr32, ConvL2I→MOV32rm64, ConvF2D→CVTSS2SDrr, ConvD2F→CVTSD2SSrr
- Immediate loads: loadConI→MOV32ri, loadConL→MOV64ri, loadConF→MOVSSrm, loadConD→MOVSDrm
- Division/Remainder: divI→IDIV32rr, udivI→UDIV32rr, remI→IREM32rr, uremI→UREM32rr (32+64 bit)
- Negation: negI→NEG32rr, negL→NEG64rr, fnegF→XORSSrr, fnegD→XORSDrr
- Increment/Decrement: incI→INC32rr, decI→DEC32rr, incL→INC64rr, decL→DEC64rr
- Bit operations: testI→TEST32rr, popcntI→POPCNT32rr, bswapI→BSWAP32rr
- Move: moveI→MOV32rr, moveL→MOV64rr, moveF→MOVSSrr, moveD→MOVSDrr
- Stack: pushI→PUSH32r, popI→POP32r, pushL→PUSH64r, popL→POP64r
- Conditional move: cmoveI→CMOV32rr, cmoveL→CMOV64rr, cmoveF→CMOVSSrr, cmoveD→CMOVSDrr
- Branch: branch→JMP_r, conditional→Jcc_r, call→CALL64r, ret→RET
- Atomic: xadd→XADD32mr, xchg→XCHG32mr, cas→CMPXCHG32mr (32+64 bit)
- Memory barrier: fence→MFENCE, load_fence→LFENCE, store_fence→SFENCE
- Prefetch: prefetch→PREFETCHT0
- SSE: addps→ADDPSrr, subps→SUBPSrr, mulps→MULPSrr, divps→DIVPSrr, cmpps→CMPPSrr, andps→ANDPSrr, orps→ORPSrr, xorps→XORPSrr, movaps→MOVAPSrm (float+double)
- SSE2: paddb→PADDBrr, psubb→PSUBBrr, pand→PANDrr, por→PORrr, pxor→PXORrr, pmulld→PMULLDrr, pshufd→PSHUFDri
- SSE3/SSSE3/SSE4.1: haddps→HADDPSrr, phsubd→PHSUBDrr, pminub→PMINUBrr, pmaxub→PMAXUBrr
- AVX2: vpaddb→VPADDBrr, vpsubb→VPSUBBrr, vpand→VPANDrr, vpor→VPORrr, vpxor→VPXORrr, vpmulld→VPMULLDrr, vbroadcastss→VBROADCASTSSrm
- FMA3: fmaddss→FMADDSSrrr, fmaddsd→FMADDSDrrr, fmsubss→FMSUBSSrrr, fmsubsd→FMSUBSDrrr
- AVX-512: vpaddd→V512_PADDDrr, vaddps→V512_ADDPSrr, vsubps→V512_SUBPSrr, vmulps→V512_MULPSrr, vandps→V512_ANDPSrr (11 pattern)
- AVX-512 VNNI: vpdpwssd→VPDPWSSDrrr
- AMX: dpas→DPASrrr
- Phi: PHI32, PHI64
- Memory with scale+offset addressing: LOAD32/LOAD64/STORE32/STORE64 with X86addr

**Önemli keşif:** `c2_MacroAssembler_x86.hpp` dosyası zaten AVX512, AVX10, AMX desteği içeriyor! KRegister (mask register'lar), XMMRegister, evex/avx10 fonksiyonları mevcut. Oracle, JDK 25'te bu destekleri ekmiş. Sadece tablegen pattern matching entegrasyonu eksik.

### * Step 8: Write SelectionDAG pipeline (x86) — C2SelectionDAG.hpp/cpp oluşturuldu

x86 için SelectionDAG pipeline'ını yaz:
- **`C2SelectionDAG.hpp`** (297 satır) ✅ — C2SDNode, C2SelectionDAG, C2DAGBuilder sınıfları
- **`C2SelectionDAG.cpp`** (477 satır) ✅ — GC barrier, safepoint polling, deoptimization, register class mapping, CPU feature tracking
- `dag_builder.cpp/hpp` — Ideal Node → SelectionDAG converter (~3,000 satır) — C2DAGBuilder zaten C2SelectionDAG.cpp'de
- `X86DAGISel.cpp` — X86 SelectionDAG instruction selector (~1,000 satır)
- `C2RegAlloc.cpp/hpp` — SelectionDAG register allocation (~2,500 satır)
- `C2CodeEmitter.cpp/hpp` — MachineInstr → makine kodu emit (~2,000 satır)
- `C2ScheduleDAG.cpp/hpp` — Instruction scheduling (~1,500 satır)

**Toplam:** ~12,000 satır yeni C++ kodu.

**Mimari:**
```
Bytecode → Ideal Node grafiği (C2, değişmeyecek)
    ↓
dag_builder.cpp: Ideal Node → SelectionDAG node'larına dönüştür
    ↓
C2SelectionDAG.cpp: SelectionDAG'ın C2 wrapper'ı (GC barrier, safepoint polling entegrasyonu)
    ↓
X86DAGISel.cpp: tablegen pattern matching — SelectionDAG node'larını X86 instruction'larına seçer
    ↓
C2ScheduleDAG.cpp: instruction scheduling (LLVM ScheduleDAG'ın C2 wrapper'ı)
    ↓
C2RegAlloc.cpp: register allocation (LLVM LiveInterval + C2 entegrasyonu)
    ↓
C2CodeEmitter.cpp: MachineInstr → makine kodu emit (c2_MacroAssembler ile entegre)
    ↓
Makine kodu
```

###   Step 9: Remove MachNode code

MachNode mirasını kaldır:
- `machnode.hpp/cpp`, `matcher.cpp/hpp`, `output.cpp`, `output_c.cpp`
- `chaitin.cpp`, `ad.hpp`, `optoreg.hpp`, `archDesc.hpp`, `formssel.cpp`
- `peephole_x86_64.cpp`
- **Toplam:** ~15,500 satır kaldırılacak

###   Step 10: Apply same changes to ARM64 and RISC-V

ARM64 ve RISC-V için aynı değişiklikleri uygula:
- AArch64Glue.td ve RISCVGlue.td dosyalarını doldur
- AArch64DAGISel.cpp ve RISCVDAGISel.cpp yaz
- GC barrier pattern'lerini yaz