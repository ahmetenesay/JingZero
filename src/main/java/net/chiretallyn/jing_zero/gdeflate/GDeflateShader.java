package net.chiretallyn.jing_zero.gdeflate;

/**
 * DirectStorage / NVIDIA GDeflate (32-way interleaved 64 KB tile) GPU Compute Decompressor
 * ported from HLSL (SM 6.0/6.5) to Vulkan GLSL 4.60.
 * <p>
 * Compiled at runtime via {@code net.chiretallyn.shaderc} into SPIR-V.
 * Currently excluded from Gradle {@code javac} compilation until the native GDeflate encoder/DLL
 * integration is wired.
 */
public final class GDeflateShader {

    private GDeflateShader() {}

    /**
     * Vulkan GLSL 4.60 compute shader source for GDeflate decompression.
     * <p>
     * Descriptor bindings (std430 SSBOs):
     * <ul>
     *   <li>{@code binding = 0}: {@code InputBuffer} (readonly) - compressed GDeflate tile streams</li>
     *   <li>{@code binding = 1}: {@code ControlBuffer} (coherent) - numStreams + [inPos, outPos] pairs</li>
     *   <li>{@code binding = 2}: {@code OutputBuffer} (coherent) - decompressed destination buffer</li>
     *   <li>{@code binding = 3}: {@code ScratchBuffer} (coherent) - per-stream atomic tile index counters</li>
     * </ul>
     */
    public static final String GLSL_COMPUTE_DECOMPRESS = """
            #version 460 core
            #extension GL_EXT_shader_explicit_arithmetic_types_int64 : require
            #extension GL_KHR_shader_subgroup_basic : require
            #extension GL_KHR_shader_subgroup_vote : require
            #extension GL_KHR_shader_subgroup_ballot : require
            #extension GL_KHR_shader_subgroup_arithmetic : require
            #extension GL_KHR_shader_subgroup_shuffle : require

            // Uncomment to force hardware subgroup intrinsics (requires subgroup size == 32)
            // #define USE_SUBGROUP_OPS

            #define NUM_BITSTREAMS 32u
            #define NUM_THREADS NUM_BITSTREAMS

            #define kDefaultTileSize (64u * 1024u)
            #define kStreamHeaderSize 8u
            #define kMaxSymbols (288u + 32u)
            #define kDistanceCodesBase 288u
            #define kMaxCodeLen 15u

            layout(local_size_x = 32, local_size_y = 1, local_size_z = 1) in;

            layout(std430, binding = 0) readonly buffer InputBuffer {
                uint data[];
            } inputBuf;

            layout(std430, binding = 1) coherent buffer ControlBuffer {
                uint data[];
            } controlBuf;

            layout(std430, binding = 2) coherent buffer OutputBuffer {
                uint data[];
            } outputBuf;

            layout(std430, binding = 3) coherent buffer ScratchBuffer {
                uint data[];
            } scratchBuf;

            // Byte-addressed buffer helpers
            uint inputLoad(uint byteOffset) {
                return inputBuf.data[byteOffset >> 2u];
            }

            uint controlLoad(uint byteOffset) {
                return controlBuf.data[byteOffset >> 2u];
            }

            uint controlAtomicCompSwap(uint byteOffset, uint compareVal, uint newVal) {
                return atomicCompSwap(controlBuf.data[byteOffset >> 2u], compareVal, newVal);
            }

            uint outputLoad(uint byteOffset) {
                return outputBuf.data[byteOffset >> 2u];
            }

            void outputStore(uint byteOffset, uint val) {
                outputBuf.data[byteOffset >> 2u] = val;
            }

            void outputInterlockedOr(uint byteOffset, uint val) {
                atomicOr(outputBuf.data[byteOffset >> 2u], val);
            }

            uint scratchInterlockedAdd(uint byteOffset, uint val) {
                return atomicAdd(scratchBuf.data[byteOffset >> 2u], val);
            }

            uint ControlStreamOffset(uint streamIndex) {
                return 4u + streamIndex * 8u;
            }

            uint ControlStreamInOffset(uint streamIndex) {
                return ControlStreamOffset(streamIndex);
            }

            uint ControlStreamOutOffset(uint streamIndex) {
                return ControlStreamInOffset(streamIndex) + 4u;
            }

            uint ScratchStreamTileIndexOffset(uint streamIndex) {
                return streamIndex * 4u;
            }

            uint bitMask(uint n) {
                return (n >= 32u) ? 0xffffffffu : ((1u << n) - 1u);
            }

            uint ltMask(uint tid) {
                return bitMask(tid);
            }

            uint extractBitsVal(uint data, uint pos, uint n, uint baseVal) {
                return ((data >> pos) & bitMask(n)) + baseVal;
            }

            shared uint g_tmp[NUM_THREADS];
            shared uint g_tmp1[NUM_THREADS];
            shared uint g_tmp2[NUM_THREADS];
            shared uint g_tmp3[NUM_THREADS];

            // Shared scratch storage for code length array (4-bit nibbles)
            shared uint g_buf_data[64];

            // Shared Huffman symbol table
            shared uint g_lut_symbols[kMaxSymbols];

            // Shared decoder pair state
            shared uint dec_baseCodes[NUM_THREADS];
            shared uint dec_offsets[NUM_THREADS];

            uint vote(bool p, uint tid) {
            #ifdef USE_SUBGROUP_OPS
                return subgroupBallot(p).x;
            #else
                g_tmp1[tid] = p ? (1u << tid) : 0u;
                barrier();
                memoryBarrierShared();
                for (uint i = NUM_THREADS >> 1u; i > 0u; i >>= 1u) {
                    if (tid < i) {
                        g_tmp1[tid] |= g_tmp1[tid + i];
                    }
                    barrier();
                    memoryBarrierShared();
                }
                uint ballot = g_tmp1[0];
                barrier();
                memoryBarrierShared();
                return ballot;
            #endif
            }

            uint shuffleVal(uint value, uint idx, uint tid) {
            #ifdef USE_SUBGROUP_OPS
                return subgroupShuffle(value, idx);
            #else
                g_tmp1[tid] = value;
                barrier();
                memoryBarrierShared();
                uint res = g_tmp1[idx];
                barrier();
                memoryBarrierShared();
                return res;
            #endif
            }

            uint broadcastVal(uint value, uint idx, uint tid) {
            #ifdef USE_SUBGROUP_OPS
                return subgroupBroadcast(value, idx);
            #else
                barrier();
                memoryBarrierShared();
                if (tid == idx) {
                    g_tmp1[0] = value;
                }
                barrier();
                memoryBarrierShared();
                return g_tmp1[0];
            #endif
            }

            bool allTrue(bool p, uint tid) {
            #ifdef USE_SUBGROUP_OPS
                return subgroupAll(p);
            #else
                return vote(p, tid) == 0xffffffffu;
            #endif
            }

            uint scanExclusive(uint value, uint tid) {
            #ifdef USE_SUBGROUP_OPS
                return subgroupExclusiveAdd(value);
            #else
                uint sum = value;
                for (uint i = 1u; i < NUM_THREADS; i <<= 1u) {
                    uint other = shuffleVal(sum, (tid >= i) ? (tid - i) : 0u, tid);
                    sum += (tid >= i) ? other : 0u;
                }
                return sum - value;
            #endif
            }

            uint scan16Inclusive(uint value, uint tid) {
                for (uint i = 1u; i < (NUM_THREADS >> 1u); i <<= 1u) {
                    uint other = shuffleVal(value, ((tid & 15u) >= i) ? (tid - i) : 0u, tid);
                    value += ((tid & 15u) >= i) ? other : 0u;
                }
                return value;
            }

            uint matchVal(uint value, uint tid) {
            #ifdef USE_SUBGROUP_OPS
                uint mask = 0u;
                for (uint i = 0u; i < NUM_THREADS; i++) {
                    mask |= (subgroupShuffle(value, i) == value ? 1u : 0u) << i;
                }
                return mask;
            #else
                uint mask = 0u;
                g_tmp1[tid] = value;
                barrier();
                memoryBarrierShared();
                for (uint i = 0u; i < NUM_THREADS; i++) {
                    barrier();
                    memoryBarrierShared();
                    mask |= (g_tmp1[i] == value) ? (1u << i) : 0u;
                }
                barrier();
                memoryBarrierShared();
                return mask;
            #endif
            }

            uint ReadOutputByte(uint offset) {
                uint offsetMod4 = offset & 3u;
                uint alignedOffset = offset - offsetMod4;
                uint shift = offsetMod4 << 3u;
                return (outputLoad(alignedOffset) >> shift) & 0xffu;
            }

            void StoreByte(uint offset, uint data) {
                uint offsetMod4 = offset & 3u;
                uint alignedOffset = offset - offsetMod4;
                uint shift = offsetMod4 << 3u;
                outputInterlockedOr(alignedOffset, (data & 0xffu) << shift);
            }

            // TileStream structures & helpers
            struct TileParams {
                uint inPos;
                uint inSize;
                uint outPos;
                uint outSize;
            };

            struct TileStream {
                uint m_word1;
                uint m_word2;
                uint m_numTiles;
            };

            uint TileStream_GetField(uint value, uint bitsOffset, uint bitsLength) {
                uint m = (1u << bitsLength) - 1u;
                return (value >> bitsOffset) & m;
            }

            TileStream TileStream_construct(uint streamInPos) {
                TileStream ts;
                ts.m_word1 = inputLoad(streamInPos);
                ts.m_word2 = inputLoad(streamInPos + 4u);
                ts.m_numTiles = TileStream_GetField(ts.m_word1, 16u, 16u);
                return ts;
            }

            uint TileStream_GetLastTileSize(TileStream ts) {
                uint lastTileSize = TileStream_GetField(ts.m_word2, 2u, 18u);
                return (lastTileSize > 0u) ? lastTileSize : kDefaultTileSize;
            }

            TileParams TileStream_GetTileParams(TileStream ts, uint streamInPos, uint streamOutPos, uint tileIdx) {
                TileParams params;
                uint tileTablePos = streamInPos + kStreamHeaderSize;

                params.inPos = (tileIdx > 0u) ? inputLoad(tileTablePos + tileIdx * 4u) : 0u;

                if (tileIdx == ts.m_numTiles - 1u) {
                    params.inSize = inputLoad(tileTablePos);
                } else {
                    params.inSize = inputLoad(tileTablePos + (tileIdx + 1u) * 4u) - params.inPos;
                }

                params.outPos = streamOutPos + tileIdx * kDefaultTileSize;
                params.outSize = (tileIdx < ts.m_numTiles - 1u) ? kDefaultTileSize : TileStream_GetLastTileSize(ts);

                uint streamDataStartPos = tileTablePos + ts.m_numTiles * 4u;
                params.inPos += streamDataStartPos;
                return params;
            }

            // 32-way interleaved BitReader
            struct BitReader {
                uint base;
                uint cnt;
                uint64_t buf;
            };

            void BitReader_init(inout BitReader br, uint i, uint tid) {
                br.cnt = NUM_BITSTREAMS;
                br.buf = uint64_t(inputLoad(i + tid * 4u));
                br.base = i + NUM_BITSTREAMS * 4u;
            }

            void BitReader_refill(inout BitReader br, bool p, uint tid) {
                p = p && (br.cnt < NUM_BITSTREAMS);
                uint ballot = vote(p, tid);
                uint offset = uint(bitCount(ballot & ltMask(tid))) * 4u;
                if (p) {
                    br.buf |= uint64_t(inputLoad(br.base + offset)) << br.cnt;
                    br.cnt += NUM_BITSTREAMS;
                }
                br.base += uint(bitCount(ballot)) * 4u;
            }

            void BitReader_eat(inout BitReader br, uint n, uint tid, bool p) {
                if (p) {
                    br.buf >>= n;
                    br.cnt -= n;
                }
                BitReader_refill(br, p, tid);
            }

            uint BitReader_peek(BitReader br, uint n) {
                return uint(br.buf) & bitMask(n);
            }

            uint BitReader_peekAll(BitReader br) {
                return uint(br.buf);
            }

            uint BitReader_read(inout BitReader br, uint n, uint tid, bool p) {
                uint bits = p ? (uint(br.buf) & bitMask(n)) : 0u;
                BitReader_eat(br, n, tid, p);
                return bits;
            }

            // Scratch nibble array helpers
            void Scratch_clear(uint tid) {
                g_buf_data[tid] = 0u;
                g_buf_data[tid + NUM_THREADS] = 0u;
            }

            uint Scratch_get4b(uint i) {
                return (g_buf_data[i >> 3u] >> (4u * (i & 7u))) & 15u;
            }

            void set4b(uint nibbles, uint n, uint i) {
                nibbles |= (nibbles << 4u);
                nibbles |= (nibbles << 8u);
                nibbles |= (nibbles << 16u);
                nibbles &= ~uint(int(0xf0000000) >> int(28u - n * 4u));

                uint baseIdx = i >> 3u;
                uint shift = i & 7u;

                atomicOr(g_buf_data[baseIdx], nibbles << (shift * 4u));
                if (shift + n > 8u) {
                    atomicOr(g_buf_data[baseIdx + 1u], nibbles >> ((8u - shift) * 4u));
                }
            }

            // SymbolTable helpers
            uint SymbolTable_scatter(uint sym, uint len, uint offset, uint tid) {
                uint m = matchVal(len, tid);
                if (len != 0u) {
                    g_lut_symbols[offset + uint(bitCount(m & ltMask(tid)))] = sym;
                }
                return m;
            }

            void SymbolTable_init(uint hlit, uint offsets, uint tid) {
                if (tid != 15u && tid != 31u) {
                    g_tmp[tid + 1u] = offsets;
                }
                barrier();
                memoryBarrierShared();

                for (uint i = 0u; i < 256u / NUM_THREADS; i++) {
                    uint sym = i * NUM_THREADS + tid;
                    uint len = Scratch_get4b(sym);
                    uint m = SymbolTable_scatter(sym, len, g_tmp[len], tid);
                    int firstBit = findLSB(m);
                    if (firstBit >= 0 && tid == uint(firstBit)) {
                        g_tmp[len] += uint(bitCount(m));
                    }
                    barrier();
                    memoryBarrierShared();
                }

                uint symLast = 8u * NUM_THREADS + tid;
                uint lenLast = (symLast < hlit) ? Scratch_get4b(symLast) : 0u;
                SymbolTable_scatter(symLast, lenLast, g_tmp[lenLast], tid);

                uint lenDist = Scratch_get4b(tid + hlit);
                SymbolTable_scatter(tid, lenDist, kDistanceCodesBase + g_tmp[16u + lenDist], tid);
            }

            // DecoderPair helpers
            void DecoderPair_init(uint counts, uint maxlen, uint tid) {
                dec_offsets[tid] = scan16Inclusive(counts, tid);

                g_tmp1[tid] = counts;
                barrier();
                memoryBarrierShared();

                uint baseCode = 0u;
                for (uint i = 1u; i < maxlen; i++) {
                    uint lane = tid & 15u;
                    uint count = g_tmp1[(tid & 16u) + i];
                    if (lane >= i) {
                        baseCode += count << (lane - i);
                    }
                }

                uint lane = tid & 15u;
                uint tmp = baseCode << (32u - lane);
                dec_baseCodes[tid] = (tmp < baseCode || lane >= maxlen) ? 0xffffffffu : tmp;
                barrier();
                memoryBarrierShared();
            }

            uint DecoderPair_len4code(uint code, uint base) {
                uint len = 1u;
                if (code >= dec_baseCodes[7u + base]) {
                    len = 8u;
                }
                if (code >= dec_baseCodes[len + 3u + base]) {
                    len += 4u;
                }
                if (code >= dec_baseCodes[len + 1u + base]) {
                    len += 2u;
                }
                if (code >= dec_baseCodes[len + base]) {
                    len += 1u;
                }
                return len;
            }

            uint DecoderPair_id4code(uint code, uint len, uint base) {
                uint i = len + base - 1u;
                return dec_offsets[i] + ((code - dec_baseCodes[i]) >> (32u - len));
            }

            uint DecoderPair_decode(uint bits, out uint len, bool isdist) {
                uint code = bitfieldReverse(bits);
                uint base = isdist ? 16u : 0u;
                len = DecoderPair_len4code(code, base);
                return g_lut_symbols[DecoderPair_id4code(code, len, base) + (isdist ? kDistanceCodesBase : 0u)];
            }

            uint GetHistogram(uint cnt, uint len, uint tid) {
                g_tmp[tid] = 0u;
                barrier();
                memoryBarrierShared();
                if (len != 0u && tid < cnt) {
                    atomicAdd(g_tmp[len], 1u);
                }
                barrier();
                memoryBarrierShared();
                return g_tmp[tid & 15u];
            }

            uint ReadLenCodes(inout BitReader br, uint hclen, uint tid) {
                const uint lane4id[32] = uint[32](
                    3u, 17u, 15u, 13u, 11u, 9u, 7u, 5u, 4u, 6u, 8u, 10u, 12u, 14u, 16u, 18u,
                    0u, 1u, 2u, 0u, 0u, 0u, 0u, 0u, 0u, 0u, 0u, 0u, 0u, 0u, 0u, 0u
                );
                uint len = BitReader_read(br, 3u, tid, tid < hclen);
                len = shuffleVal(len, lane4id[tid], tid);
                len &= (tid < 19u) ? 0xfu : 0u;
                return len;
            }

            void UpdateHistograms(uint len, int i, int n, int hlit) {
                int cntLit = max(min(hlit - i, n), 0);
                if (cntLit != 0) {
                    atomicAdd(g_tmp[len], uint(cntLit));
                }
                int cntDist = max(min(i + n - hlit, n), 0);
                if (cntDist != 0) {
                    atomicAdd(g_tmp[16u + len], uint(cntDist));
                }
            }

            uint UnpackCodeLengths(inout BitReader br, uint hlit, uint hdist, uint hclen, uint tid) {
                uint len = ReadLenCodes(br, hclen, tid);
                uint cnts = GetHistogram(19u, len, tid);
                DecoderPair_init(cnts, 7u, tid);
                SymbolTable_scatter(tid, len, (len > 0u) ? dec_offsets[len - 1u] : 0u, tid);

                uint count = hlit + hdist;
                uint baseOffset = 0u;
                uint lastlen = 0xffffffffu;

                Scratch_clear(tid);
                g_tmp[tid] = 0u;
                barrier();
                memoryBarrierShared();

                const uint baseArr[4] = uint[4](1u, 3u, 3u, 11u);
                const uint xlenArr[4] = uint[4](0u, 2u, 3u, 7u);

                do {
                    uint symLen;
                    uint bits = BitReader_peek(br, 14u);
                    uint sym = DecoderPair_decode(bits, symLen, false);
                    uint idx = (sym <= 15u) ? 0u : (sym - 15u);

                    uint n = baseArr[idx] + ((bits >> symLen) & bitMask(xlenArr[idx]));
                    int highBit = findMSB(vote(sym != 16u, tid) & ltMask(tid));
                    uint lane = (highBit >= 0) ? uint(highBit) : 0xffffffffu;

                    uint codelen = (sym > 16u) ? 0u : sym;
                    uint prevlen = shuffleVal(codelen, (lane != 0xffffffffu) ? lane : 0u, tid);

                    if (sym == 16u) {
                        codelen = (lane == 0xffffffffu) ? lastlen : prevlen;
                    }

                    lastlen = broadcastVal(codelen, NUM_THREADS - 1u, tid);
                    barrier();
                    memoryBarrierShared();

                    baseOffset = scanExclusive(n, tid) + baseOffset;

                    if (baseOffset < count && codelen != 0u) {
                        UpdateHistograms(codelen, int(baseOffset), int(n), int(hlit));
                        set4b(codelen, n, baseOffset);
                    }

                    BitReader_eat(br, symLen + xlenArr[idx], tid, baseOffset < count);

                    baseOffset = broadcastVal(baseOffset + n, NUM_THREADS - 1u, tid);
                    barrier();
                    memoryBarrierShared();
                } while (allTrue(baseOffset < count, tid));

                barrier();
                memoryBarrierShared();
                return g_tmp[tid];
            }

            void WriteOutput(uint dst, uint offset, uint dist, uint length, uint byteVal, bool iscopy, uint tid) {
                dst += offset;
                if (!iscopy && length != 0u) {
                    StoreByte(dst, byteVal);
                }

                uint m = vote(iscopy, tid);
                while (m != 0u) {
                    uint lane = uint(findLSB(m));

                    g_tmp1[tid] = dist;
                    g_tmp2[tid] = length;
                    g_tmp3[tid] = dst;
                    barrier();
                    memoryBarrierShared();

                    uint off = g_tmp1[lane];
                    uint len = g_tmp2[lane];
                    uint outPtr = g_tmp3[lane];

                    for (uint i = tid; i < len; i += NUM_THREADS) {
                        uint data = ReadOutputByte(outPtr + (i % off) - off);
                        StoreByte(i + outPtr, data);
                    }

                    m &= (m - 1u);
                }
            }

            uint TranslateSymbol(inout BitReader br, uint sym, uint len, uint bits, bool isdist, uint tid, bool p) {
                const uint baseDist[32] = uint[32](
                       1u,    2u,    3u,     4u,     5u,     7u,     9u,    13u,
                      17u,   25u,   33u,    49u,    65u,    97u,   129u,   193u,
                     257u,  385u,  513u,   769u,  1025u,  1537u,  2049u,  3073u,
                    4097u, 6145u, 8193u, 12289u, 16385u, 24577u, 32769u, 49153u
                );

                const uint baseLength[31] = uint[31](
                      0u,   3u,   4u,   5u,   6u,  7u,  8u,  9u,
                     10u,  11u,  13u,  15u,  17u, 19u, 23u, 27u,
                     31u,  35u,  43u,  51u,  59u, 67u, 83u, 99u,
                    115u, 131u, 163u, 195u, 227u,  3u,  0u
                );

                const uint extraDist[32] = uint[32](
                    0u,  0u,  0u,  0u,  1u,  1u,  2u,  2u,
                    3u,  3u,  4u,  4u,  5u,  5u,  6u,  6u,
                    7u,  7u,  8u,  8u,  9u,  9u, 10u, 10u,
                   11u, 11u, 12u, 12u, 13u, 13u, 14u, 14u
                );

                const uint extraLength[31] = uint[31](
                    0u, 0u, 0u, 0u, 0u,  0u, 0u, 0u,
                    0u, 1u, 1u, 1u, 1u,  2u, 2u, 2u,
                    2u, 3u, 3u, 3u, 3u,  4u, 4u, 4u,
                    4u, 5u, 5u, 5u, 5u, 16u, 0u
                );

                uint base = isdist ? baseDist[sym] : ((sym >= 256u) ? baseLength[sym - 256u] : 1u);
                uint n = isdist ? extraDist[sym] : ((sym >= 256u) ? extraLength[sym - 256u] : 0u);

                BitReader_eat(br, len + n, tid, isdist || p);
                return base + ((bits >> len) & bitMask(n));
            }

            uint CompressedBlock(inout BitReader br, uint hlit, uint counts, uint dst, uint tid) {
                DecoderPair_init(counts, 15u, tid);
                SymbolTable_init(hlit, dec_offsets[tid], tid);

                uint len;
                uint sym = DecoderPair_decode(BitReader_peek(br, 31u), len, false);

                uint eob = vote(sym == 256u, tid);
                bool oob = (eob & ltMask(tid)) != 0u;

                uint value = TranslateSymbol(br, sym, len, BitReader_peekAll(br), false, tid, !oob);

                uint length = oob ? 0u : value;
                uint offset = scanExclusive(length, tid);

                bool iscopy = (sym > 256u);
                uint byteVal = sym;

                while (eob == 0u) {
                    sym = DecoderPair_decode(BitReader_peek(br, 31u), len, iscopy);

                    eob = vote(sym == 256u, tid);
                    oob = (eob & ltMask(tid)) != 0u;

                    value = TranslateSymbol(br, sym, len, BitReader_peekAll(br), iscopy, tid, !oob);
                    WriteOutput(dst, offset, value, length, byteVal, iscopy, tid);

                    dst += broadcastVal(offset + length, NUM_THREADS - 1u, tid);
                    barrier();
                    memoryBarrierShared();

                    length = (iscopy || oob) ? 0u : value;
                    offset = scanExclusive(length, tid);

                    iscopy = (sym > 256u);
                    byteVal = sym;
                }

                sym = DecoderPair_decode(BitReader_peek(br, 31u), len, true);
                iscopy = iscopy && !oob;
                uint dist = TranslateSymbol(br, sym, len, BitReader_peekAll(br), iscopy, tid, false);
                WriteOutput(dst, offset, dist, length, byteVal, iscopy, tid);

                uint res = dst + broadcastVal(offset + length, NUM_THREADS - 1u, tid);
                barrier();
                memoryBarrierShared();
                return res;
            }

            uint UncompressedBlock(inout BitReader br, uint dst, uint size, uint tid) {
                uint nrounds = size / NUM_THREADS;
                while (nrounds > 0u) {
                    nrounds--;
                    StoreByte(dst + tid, BitReader_read(br, 8u, tid, true));
                    dst += NUM_THREADS;
                }

                uint rem = size % NUM_THREADS;
                if (rem != 0u) {
                    uint byteVal = BitReader_read(br, 8u, tid, tid < rem);
                    if (tid < rem) {
                        StoreByte(dst + tid, byteVal);
                    }
                    dst += rem;
                }
                return dst;
            }

            uint FixedCodeLengths(uint tid) {
                g_buf_data[tid] = (tid < 18u) ? 0x88888888u : 0x99999999u;
                g_buf_data[tid + 32u] = (tid < 3u) ? 0x77777777u : ((tid < 4u) ? 0x88888888u : 0x55555555u);
                return (tid == 7u) ? 24u : ((tid == 8u) ? 152u : ((tid == 9u) ? 112u : ((tid == 21u) ? 32u : 0u)));
            }

            void DecompressTile(TileParams params, uint tid) {
                BitReader br;
                BitReader_init(br, params.inPos, tid);

                bool done;
                uint dst = params.outPos;

                for (uint i = tid; i < (params.outSize + 3u) / 4u; i += NUM_THREADS) {
                    outputStore(dst + i * 4u, 0u);
                }

                do {
                    uint header = broadcastVal(BitReader_peekAll(br), 0u, tid);
                    barrier();
                    memoryBarrierShared();

                    done = extractBitsVal(header, 0u, 1u, 0u) != 0u;
                    uint btype = extractBitsVal(header, 1u, 2u, 0u);

                    BitReader_eat(br, 3u, tid, tid == 0u);

                    uint counts = 0u;
                    uint hlit = 0u;

                    if (btype == 2u) {
                        hlit = extractBitsVal(header, 3u, 5u, 257u);
                        uint hdist = extractBitsVal(header, 8u, 5u, 1u);
                        BitReader_eat(br, 14u, tid, tid == 0u);
                        counts = UnpackCodeLengths(br, hlit, hdist, extractBitsVal(header, 13u, 4u, 4u), tid);
                        dst = CompressedBlock(br, hlit, counts, dst, tid);
                    } else if (btype == 1u) {
                        counts = FixedCodeLengths(tid);
                        dst = CompressedBlock(br, 288u, counts, dst, tid);
                    } else if (btype == 0u) {
                        uint size = broadcastVal(BitReader_read(br, 16u, tid, tid == 0u), 0u, tid);
                        barrier();
                        memoryBarrierShared();
                        dst = UncompressedBlock(br, dst, size, tid);
                    }
                } while (!done);
            }

            void main() {
                uint tid = gl_LocalInvocationID.x;

                int numStreamsLeft = 0;
                if (tid == 0u) {
                    numStreamsLeft = int(controlLoad(0u));
                }

                numStreamsLeft = int(broadcastVal(uint(numStreamsLeft), 0u, tid));
                barrier();
                memoryBarrierShared();

                while (numStreamsLeft > 0) {
                    uint streamIdx = uint(numStreamsLeft - 1);
                    uint streamInPos = controlLoad(ControlStreamInOffset(streamIdx));
                    uint streamOutPos = controlLoad(ControlStreamOutOffset(streamIdx));
                    TileStream tileStream = TileStream_construct(streamInPos);

                    while (true) {
                        uint tileIdx = 0xffffffffu;
                        if (tid == 0u) {
                            tileIdx = scratchInterlockedAdd(ScratchStreamTileIndexOffset(streamIdx), 1u);
                        }
                        tileIdx = broadcastVal(tileIdx, 0u, tid);
                        barrier();
                        memoryBarrierShared();

                        if (tileIdx >= tileStream.m_numTiles) {
                            break;
                        }

                        TileParams params = TileStream_GetTileParams(tileStream, streamInPos, streamOutPos, tileIdx);
                        DecompressTile(params, tid);
                    }

                    if (tid == 0u) {
                        uint prevNumStreamsLeft = controlAtomicCompSwap(0u, uint(numStreamsLeft), uint(numStreamsLeft - 1));
                        if (prevNumStreamsLeft == uint(numStreamsLeft)) {
                            numStreamsLeft--;
                        } else {
                            numStreamsLeft = int(prevNumStreamsLeft);
                        }
                    }

                    numStreamsLeft = int(broadcastVal(uint(numStreamsLeft), 0u, tid));
                    barrier();
                    memoryBarrierShared();
                }
            }
            """;
}
