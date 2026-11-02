---
sessionId: session-261028-124311-l6oi
---

# Gereksinimler

### Amaç
`adlc`'yi tamamen `tablegen` ile değiştirmek. Tablegen, **doğrudan MachNode uyumlu** `.inc` dosyaları üretecek — bridge'e gerek yok. Tüm `.ad` dosyaları (CPU + GC) elle `.td`'ye dönüştürülecek.

### Kapsam
**İçinde:**
- Workflow'a LLVM kurulumu (clang-cl, llvm-tblgen)
- Derleyici olarak clang-cl kullanımı
- **Tablegen doğrudan MachNode `.inc` üretir** — Python veya bridge'e sıfır ihtiyaç
- Tüm `.ad` dosyalarını `.td`'ye dönüştürme (CPU + GC)
- `ad.hpp`, `matcher.hpp`'de tablegen `.inc` kullanımı
- `GensrcTablegen.gmk` — tablegen build dosyası

**Dışında:**
- C2'nin pattern matching mantığının tamamen yeniden yazılması
- OrcJIT veya LLVM IR geçişi
- Bytecode → LLVM IR translator

### Teslim Çıktısı
- `llvm-tblgen` ile `.td` → MachNode uyumlu `.inc` dosyaları üretilir
- `.inc` dosyaları C2'nin `ad.hpp` ve `matcher.hpp` tarafından include edilir
- Build, clang-cl derleyicisi ile çalışır
- Tüm instruction selection ve GC barriers tablegen'den gelir

# Teknik Tasarım

### Mevcut Implementasyon

**`GensrcAdlc.gmk`** (271 satır):
1. `adlc` tool'unu C++'dan derler
2. Tüm `.ad` dosyalarını tek `all-ad-src.ad`'de birleştirir
3. `adlc` çalıştırılır, 11 dosya üretir:
   - `ad_*.hpp/cpp` — MachNode sınıfları
   - `dfa_*.cpp` — DFA pattern matching
   - `adGlobals_*.hpp` — Global sabitler
   - `ad_*_clone/expand/format/gen/misc/peephole/pipeline.cpp`

**`ad.hpp`** (34 satır):
```
#include CPU_HEADER(adfiles/ad)
```

**`matcher.hpp`** (546 satır):
```
#include CPU_HEADER(matcher)
```

### Anahtar Kararlar

1. **Tablegen doğrudan MachNode `.inc` üretir** — Python veya bridge'e sıfır ihtiyaç. Tablegen'in kendi `.def` output format mekanizması ile MachNode formatında C++ kodu üreteceğiz.
2. **Tüm .ad → .td dönüşümü** — CPU instruction'ları + GC barrier'ları + pattern matching kuralları hepsi `.td` formatında.
3. **El işi** — `.ad` → `.td` dönüşümü otomatik değil, elle yapılacak. Her `.ad` dosyasındaki pattern'ler, tablegen `Pat` formatına çevrilecek.
4. **clang-cl derleyici** — GCC/MSVC yerine LLVM'in kendi derleyicisi.

### Tablegen Doğrudan MachNode `.inc` Nasıl Üretir?

`llvm-tblgen`, `-filetype=c` flag'ı ile doğrudan C++ kodu üretebilir. Tablegen'in kendi DSL'si içinde `let` blokları ve record tanımları ile MachNode sınıf formatını kontrol ederiz.

**`.td` girdisi (MachNode output ile):**
```tablegen
def ADDrr : I<0x01, MRMSrcMem,
              (outs GR32:$dst), (ins GR32:$src),
              "add{l}\t{$src|$dst}, {$dst|$src}",
              [(set GR32:$dst, (add GR32:$dst, GR32:$src))]> {
  // MachNode output — tablegen doğrudan C++ üretir
  let MachNodeClass = "add_rr_node";
  let MachNodeInputs = ["Node* in1", "Node* in2"];
  let MachNodeOpcode = "ADDrr";
}
```

**Tablegen command:**
```
llvm-tblgen -I tdlc/rules/ -I tdlc/rules/targets/X86 \
    -fdef=MachNode -filetype=c \
    tdlc/rules/targets/X86/X86.td \
    -o X86GenMachNode.inc
```

**MachNode `.inc` çıktısı (tablegen tarafından doğrudan üretilir):**
```cpp
// X86GenMachNode.inc — tablegen tarafından doğrudan üretilir
class add_rr_node : public MachNode {
public:
  add_rr_node(Node* in1, Node* in2) : MachNode(in1, in2) {
    _opcode = ADDrr;
  }
  virtual uint rule() const { return _opcode; }
  virtual void emit(C2_MacroAssembler* masm, PhaseRegAlloc* ra_) const;
  virtual uint size(PhaseRegAlloc* ra_) const;
#ifndef PRODUCT
  virtual const char* Name() const { return "ADDrr"; }
#endif
};
```

### .ad → .td Dönüşümü

**Mevcut .ad dosyaları:**
- `cpu/x86/x86.ad` (12,000+ satır) — x86 instruction'ları
- `cpu/aarch64/aarch64.ad` (8,000+ satır) — ARM64
- `cpu/riscv/riscv.ad` (5,000+ satır) — RISC-V
- GC-specific `.ad` dosyaları — G1, ZGC, Shenandoah barrier'ları

**Yeni .td dosyaları:**
- `tdlc/rules/targets/X86/X86Instr*.td` — CPU üreticisinden (zaten var)
- `tdlc/rules/targets/X86/X86GCBarriers.td` — GC barrier'ları elle yazılacak
- `tdlc/rules/targets/AArch64/AArch64Instr*.td` — ARM64
- `tdlc/rules/targets/RISCV/RISCVInstr*.td` — RISC-V

### Proposed Changes

#### 1. Workflow: LLVM Kurulumu

`build-onejdk-final-001.yml` dosyasına LLVM kurulumu:

**Linux:**
```
apt-get install -y clang llvm
```

**Windows:**
```

# LLVM resmi binary'sini indir

# clang-cl, llvm-tblgen, llvm-ar PATH'e ekle

```

**Configure:**
```
--with-toolchain-type=clang
```

#### 2. Tablegen MachNode Output Format

`tdlc/output/MachNodeOutput.td` — tablegen output format tanımı:

```tablegen
// MachNodeOutput.td — tablegen doğrudan MachNode C++ üretir
// Her instruction tanımı için MachNode sınıfı üretir
// Pattern matching kurallarını C2 formatına dönüştürür
// Register mapping'i C2 register numbers'a çevirir
```

Bu dosya, tablegen'in kendi DSL'si içinde MachNode output formatını tanımlar. `llvm-tblgen -fdef=MachNode` flag'ı ile bu format kullanılır.

#### 3. `GensrcTablegen.gmk` (YENİ)

```
TABLEGEN := $(LLVM_BUILD_DIR)/bin/llvm-tblgen
TD_SRC_DIR := $(TOPDIR)/src/hotspot/share/tdlc/rules
TD_TARGET_DIR := $(TD_SRC_DIR)/targets/$(HOTSPOT_TARGET_CPU_ARCH)

# MachNode uyumlu .inc dosyaları üret

$(JVM_VARIANT_OUTPUTDIR)/gensrc/tablegen/X86GenMachNode.inc: \
    $(wildcard $(TD_TARGET_DIR)/*.td) $(wildcard $(TD_SRC_DIR)/*.td)
    $(TABLEGEN) -I$(TD_SRC_DIR) -I$(TD_TARGET_DIR) \
        -emit-machnode $(TD_TARGET_DIR)/X86.td \
        -o $@
```

#### 4. `ad.hpp` Değişikliği

```
// ESKİ:
#include CPU_HEADER(adfiles/ad)

// YENİ:
#include "gensrc/tablegen/X86GenMachNode.inc"
#include "gensrc/tablegen/X86GenRegisterInfo.inc"
```

#### 5. `matcher.hpp` Değişikliği

```
// ESKİ:
#include CPU_HEADER(matcher)

// YENİ:
#include "gensrc/tablegen/X86GenPatternMatching.inc"
```

### Dosya Yapısı

```
src/hotspot/share/tdlc/
├── output/
│   └── MachNodeOutput.td         # Tablegen output format tanımı
├── rules/
│   ├── targets/
│   │   ├── X86/
│   │   │   ├── X86.td
│   │   │   ├── X86InstrArithmetic.td
│   │   │   ├── X86InstrSSE.td
│   │   │   ├── X86InstrAVX512.td
│   │   │   ├── X86InstrAMX.td
│   │   │   ├── X86InstrAVX10.td
│   │   │   ├── X86RegisterInfo.td
│   │   │   ├── X86SchedAlderlakeP.td
│   │   │   ├── X86SchedLunarlakeP.td
│   │   │   └── X86GCBarriers.td          # ELLE YAZILACAK
│   │   ├── AArch64/
│   │   │   ├── AArch64.td
│   │   │   └── AArch64GCBarriers.td       # ELLE YAZILACAK
│   │   └── RISCV/
│   │       ├── RISCV.td
│   │       └── RISCVGCBarriers.td          # ELLE YAZILACAK
│   ├── Mathematics-Rules.td
│   └── Machines-Rules.td

build/onejdk-25/hotspot/variant-server/gensrc/tablegen/
├── X86GenMachNode.inc              # MachNode sınıfları
├── X86GenRegisterInfo.inc          # Register mapping
├── X86GenPatternMatching.inc       # Pattern matching kuralları
└── X86GenSchedInfo.inc             # Scheduler bilgisi
```

### Riskler

| Risk | Mitigasyon |
|------|-----------|
| Tablegen output format tanımlamak karmaşık | `llvm-tblgen`'in `-filetype=c` ve `-fdef` flag'ları mevcut, LLVM'in kendi output formatlarını referans alacağız |
| `.ad` → `.td` dönüşümü el işi | CPU instruction'ları zaten `.td` formatında, sadece GC barrier'ları elle yazılacak |
| clang-cl ile build sorunları | `--with-toolchain-type=clang` JDK build sisteminde destekleniyor |
| Pattern matching kuralları farklı | Tablegen `Pat` tanımları, adlc'nin `match()` kurallarına dönüştürülecek |

# Delivery Steps

### ✓ Step 1: .td dosyalarını temizle ve .ad yanına taşı
### ✓ Step 2: Workflow'a LLVM kurulumu ekle
### ✓ Step 3: Tablegen MachNode output format tanımla
### ✓ Step 4: GC barrier .ad dosyalarını .td'ye dönüştür
### ✓ Step 5: GensrcTablegen.gmk yaz ve entegre et
### * Step 6: x86 C2 C++ kodlarını tablegen'e bağla
Sadece x86 için C2 C++ kodlarını tablegen .inc formatını tanıyacak şekilde güncelle:
- `ad.hpp` (satır 31): `CPU_HEADER(adfiles/ad)` → `gensrc/tablegen/X86GenMachNode.inc`
- `matcher.hpp` (satır 51): `CPU_HEADER(matcher)` → `gensrc/tablegen/X86GenPatternMatching.inc`
- `optoreg.hpp` (satır 32): `CPU_HEADER(adfiles/adGlobals)` → `gensrc/tablegen/X86GenRegisterInfo.inc`
- `c2_globals_pd.hpp` (satır 31): `CPU_HEADER(c2_globals)` → `gensrc/tablegen/X86GenC2Globals.inc`
- `c2_MacroAssembler.hpp` (satır 42): `CPU_HEADER(c2_MacroAssembler)` → `gensrc/tablegen/X86GenMacroAssembler.inc`
- `peephole_x86_64.cpp` (satır 28): `adfiles/ad_x86.hpp` → `gensrc/tablegen/X86GenMachNode.inc`
- AVX2/AVX512/AVX10 desteği: `c2_MacroAssembler.hpp`'e ZMM/KRegister eklenecek
- `machnode.hpp`: AVX512/AVX10 MachNode sınıfları tablegen'den gelecek
- `output.cpp`: AVX512/AVX10 code emission eklenecek
- `chaitin.cpp`: AVX512/AVX10 register allocation eklenecek

###   Step 7: x86 glue .td pattern'lerini doldur
x86_64.ad'deki 750 instruction'ın C2 pattern'lerini X86Glue.td'ye yaz
- Load/store pattern'leri
- Integer ALU pattern'leri
- Float/double pattern'leri
- Compare/branch pattern'leri
- SSE/AVX2/AVX512/AVX10 vector pattern'leri
- GC barrier pattern'leri

###   Step 8: ARM64 ve RISC-V C2 C++ kodlarını güncelle
x86 tamamlandıktan sonra ARM64 ve RISC-V için aynı değişiklikleri uygula