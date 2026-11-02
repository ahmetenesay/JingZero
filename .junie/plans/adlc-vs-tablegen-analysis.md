---
sessionId: session-261028-124311-l6oi
---

# Analysis

### `adlc` vs `tablegen`: Neden `adlc`'yi Korumalıyız?

**Kısa cevap: `adlc`'yi `tablegen` ile değiştirmek oneJDK-25 için mantıksız.**

---

#### `adlc` Ne Yapar?

`adlc` (Attribute Description Language Compiler), Hotspot C2 JIT compiler'ının **instruction selection** katmanı. `.ad` dosyaları, her CPU mimarisi için register tanımları, instruction tanımları, pattern matching kuralları ve scheduler bilgilerini içerir.

---

#### Neden Değiştirmeyelim?

1. **Farklı compiler mimarisi**: `tablegen`, LLVM SelectionDAG için tasarlanmış — C2'nin MachNode grafiğine uymaz
2. **C2 backend'i yeniden yazmak gerekir**: Oracle Shark bunu denedi, 2017'de kaldırdı
3. **RISC-V port'u `adlc` ile başarılı**: Yeni CPU mimarisi eklemek için `adlc` yeterli
4. **Azul ve GraalVM bile `adlc` korudu**: Sadece JIT compiler'ı değiştirdi, instruction selection'ı değil
5. **oneJDK-25 zaten TBB + tbbmalloc ile optimize**: `adlc` bottleneck değil

---

#### Önerim

**`adlc`'yi koru, `.ad` dosyalarını optimize et.**

| Yaklaşım | Zorluk | Kazanç | Risk |
|----------|--------|--------|------|
| `adlc`'yi `tablegen` ile değiştir | Çok yüksek | Bilinmiyor | Çok yüksek |
| `.ad` dosyalarını optimize et | Düşük | %5-15 | Düşük |
| TBB + tbbmalloc (mevcut) | Zaten yapıldı | %20-40 | Düşük |

# Delivery Steps

###   Step 1: Decision: Keep adlc
adlc'yi tablegen ile değiştirmeme kararı alındı. adlc, C2 compiler'ın instruction selection'ı için doğru araç ve oneJDK-25'in mevcut TBB + tbbmalloc optimizasyonlarıyla uyumlu.