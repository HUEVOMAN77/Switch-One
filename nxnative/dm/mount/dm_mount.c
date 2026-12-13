// Modo Montaje, Fase 3: the dump reader behind dm_mount.h. One file on
// purpose: it is a generic (profile-independent) source of the Android host
// build (build.py's mount/*.c glob; tests/test_host_objs_partition.py counts
// it), and it must also compile alone for the synthetic-dump tests
// (tests/test_mount.py), so it depends only on libc, pthread and the vendored
// zstd decompressor the host already links. AES-128 and SHA-256 are its own
// compact implementations below: the tree had neither in C (the porter does
// this in Python, nx_extract in .NET), and no new dependency is taken for
// them. Reference for every format detail: porter/mount_meta.py (control NCA
// chain, verified against real dumps) and porter/dumps.py (containers, NCZ).
#ifndef _GNU_SOURCE
#define _GNU_SOURCE
#endif
#include "dm_mount.h"
#include <errno.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdarg.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include "zstd.h"
#include "../host/dm_perf_policy.h"   // Sistema Dual Fase 3: adaptive cache size, prefetch window, thermal governor (pure decisions)
// The thermal reading is perf_android.c's on Android; elsewhere (the synthetic
// tests, desktop) there is none and background work is allowed, as before.
__attribute__((weak)) int dm_thermal_status(void) { return -1; }

static void mlog(const char *fmt, ...) {
    va_list ap; va_start(ap, fmt);
    flockfile(stderr); fputs("[dm-mount] ", stderr); vfprintf(stderr, fmt, ap); fputc('\n', stderr); funlockfile(stderr);
    va_end(ap);
}
static int fail(char *err, size_t errn, int e, const char *fmt, ...) {
    char msg[512]; va_list ap; va_start(ap, fmt); vsnprintf(msg, sizeof msg, fmt, ap); va_end(ap);
    if (err && errn) snprintf(err, errn, "%s", msg);
    mlog("%s", msg);
    errno = e;
    return -1;
}
static uint32_t rd32(const uint8_t *p) { return (uint32_t)p[0] | (uint32_t)p[1] << 8 | (uint32_t)p[2] << 16 | (uint32_t)p[3] << 24; }
static uint64_t rd64(const uint8_t *p) { return rd32(p) | (uint64_t)rd32(p + 4) << 32; }
static void wipe(void *p, size_t n) { volatile uint8_t *v = p; while (n--) *v++ = 0; }

// ---- AES-128 -----------------------------------------------------------------
// Encrypt is T-table based (the CTR hot path: every RomFS block read goes
// through it); decrypt is byte-oriented (only the 0xC00 header, the key area
// and tickets -- a few KB at open). Tables are built once from the S-box.
static const uint8_t AES_SBOX[256] = {
    0x63,0x7c,0x77,0x7b,0xf2,0x6b,0x6f,0xc5,0x30,0x01,0x67,0x2b,0xfe,0xd7,0xab,0x76,
    0xca,0x82,0xc9,0x7d,0xfa,0x59,0x47,0xf0,0xad,0xd4,0xa2,0xaf,0x9c,0xa4,0x72,0xc0,
    0xb7,0xfd,0x93,0x26,0x36,0x3f,0xf7,0xcc,0x34,0xa5,0xe5,0xf1,0x71,0xd8,0x31,0x15,
    0x04,0xc7,0x23,0xc3,0x18,0x96,0x05,0x9a,0x07,0x12,0x80,0xe2,0xeb,0x27,0xb2,0x75,
    0x09,0x83,0x2c,0x1a,0x1b,0x6e,0x5a,0xa0,0x52,0x3b,0xd6,0xb3,0x29,0xe3,0x2f,0x84,
    0x53,0xd1,0x00,0xed,0x20,0xfc,0xb1,0x5b,0x6a,0xcb,0xbe,0x39,0x4a,0x4c,0x58,0xcf,
    0xd0,0xef,0xaa,0xfb,0x43,0x4d,0x33,0x85,0x45,0xf9,0x02,0x7f,0x50,0x3c,0x9f,0xa8,
    0x51,0xa3,0x40,0x8f,0x92,0x9d,0x38,0xf5,0xbc,0xb6,0xda,0x21,0x10,0xff,0xf3,0xd2,
    0xcd,0x0c,0x13,0xec,0x5f,0x97,0x44,0x17,0xc4,0xa7,0x7e,0x3d,0x64,0x5d,0x19,0x73,
    0x60,0x81,0x4f,0xdc,0x22,0x2a,0x90,0x88,0x46,0xee,0xb8,0x14,0xde,0x5e,0x0b,0xdb,
    0xe0,0x32,0x3a,0x0a,0x49,0x06,0x24,0x5c,0xc2,0xd3,0xac,0x62,0x91,0x95,0xe4,0x79,
    0xe7,0xc8,0x37,0x6d,0x8d,0xd5,0x4e,0xa9,0x6c,0x56,0xf4,0xea,0x65,0x7a,0xae,0x08,
    0xba,0x78,0x25,0x2e,0x1c,0xa6,0xb4,0xc6,0xe8,0xdd,0x74,0x1f,0x4b,0xbd,0x8b,0x8a,
    0x70,0x3e,0xb5,0x66,0x48,0x03,0xf6,0x0e,0x61,0x35,0x57,0xb9,0x86,0xc1,0x1d,0x9e,
    0xe1,0xf8,0x98,0x11,0x69,0xd9,0x8e,0x94,0x9b,0x1e,0x87,0xe9,0xce,0x55,0x28,0xdf,
    0x8c,0xa1,0x89,0x0d,0xbf,0xe6,0x42,0x68,0x41,0x99,0x2d,0x0f,0xb0,0x54,0xbb,0x16,
};
static uint8_t aes_isbox[256];
static uint32_t aes_te[4][256];
static uint8_t aes_mul(uint8_t a, uint8_t b) {
    uint8_t r = 0;
    while (b) { if (b & 1) r ^= a; a = (uint8_t)((a << 1) ^ (a & 0x80 ? 0x1b : 0)); b >>= 1; }
    return r;
}
static void aes_tables(void) {
    for (int i = 0; i < 256; i++) {
        uint8_t s = AES_SBOX[i];
        aes_isbox[s] = (uint8_t)i;
        uint32_t t = (uint32_t)aes_mul(s, 2) << 24 | (uint32_t)s << 16 | (uint32_t)s << 8 | aes_mul(s, 3);
        aes_te[0][i] = t;
        aes_te[1][i] = t >> 8 | t << 24;
        aes_te[2][i] = t >> 16 | t << 16;
        aes_te[3][i] = t >> 24 | t << 8;
    }
}
static pthread_once_t aes_once = PTHREAD_ONCE_INIT;
typedef struct { uint32_t rk[44]; } aes_ctx;
static void aes_key(aes_ctx *c, const uint8_t key[16]) {
    pthread_once(&aes_once, aes_tables);
    static const uint8_t rcon[10] = {1,2,4,8,16,32,64,128,27,54};
    for (int i = 0; i < 4; i++) c->rk[i] = (uint32_t)key[4*i] << 24 | (uint32_t)key[4*i+1] << 16 | (uint32_t)key[4*i+2] << 8 | key[4*i+3];
    for (int i = 4; i < 44; i++) {
        uint32_t t = c->rk[i-1];
        if (i % 4 == 0) t = (uint32_t)AES_SBOX[(t >> 16) & 0xff] << 24 | (uint32_t)AES_SBOX[(t >> 8) & 0xff] << 16 |
                            (uint32_t)AES_SBOX[t & 0xff] << 8 | AES_SBOX[t >> 24];
        if (i % 4 == 0) t ^= (uint32_t)rcon[i/4 - 1] << 24;
        c->rk[i] = c->rk[i-4] ^ t;
    }
}
static void aes_encrypt(const aes_ctx *c, const uint8_t in[16], uint8_t out[16]) {
    uint32_t s0 = ((uint32_t)in[0] << 24 | (uint32_t)in[1] << 16 | (uint32_t)in[2] << 8 | in[3]) ^ c->rk[0];
    uint32_t s1 = ((uint32_t)in[4] << 24 | (uint32_t)in[5] << 16 | (uint32_t)in[6] << 8 | in[7]) ^ c->rk[1];
    uint32_t s2 = ((uint32_t)in[8] << 24 | (uint32_t)in[9] << 16 | (uint32_t)in[10] << 8 | in[11]) ^ c->rk[2];
    uint32_t s3 = ((uint32_t)in[12] << 24 | (uint32_t)in[13] << 16 | (uint32_t)in[14] << 8 | in[15]) ^ c->rk[3];
    for (int r = 1; r < 10; r++) {
        uint32_t t0 = aes_te[0][s0 >> 24] ^ aes_te[1][(s1 >> 16) & 0xff] ^ aes_te[2][(s2 >> 8) & 0xff] ^ aes_te[3][s3 & 0xff] ^ c->rk[4*r];
        uint32_t t1 = aes_te[0][s1 >> 24] ^ aes_te[1][(s2 >> 16) & 0xff] ^ aes_te[2][(s3 >> 8) & 0xff] ^ aes_te[3][s0 & 0xff] ^ c->rk[4*r+1];
        uint32_t t2 = aes_te[0][s2 >> 24] ^ aes_te[1][(s3 >> 16) & 0xff] ^ aes_te[2][(s0 >> 8) & 0xff] ^ aes_te[3][s1 & 0xff] ^ c->rk[4*r+2];
        uint32_t t3 = aes_te[0][s3 >> 24] ^ aes_te[1][(s0 >> 16) & 0xff] ^ aes_te[2][(s1 >> 8) & 0xff] ^ aes_te[3][s2 & 0xff] ^ c->rk[4*r+3];
        s0 = t0; s1 = t1; s2 = t2; s3 = t3;
    }
    uint32_t t[4] = {
        (uint32_t)AES_SBOX[s0 >> 24] << 24 | (uint32_t)AES_SBOX[(s1 >> 16) & 0xff] << 16 | (uint32_t)AES_SBOX[(s2 >> 8) & 0xff] << 8 | AES_SBOX[s3 & 0xff],
        (uint32_t)AES_SBOX[s1 >> 24] << 24 | (uint32_t)AES_SBOX[(s2 >> 16) & 0xff] << 16 | (uint32_t)AES_SBOX[(s3 >> 8) & 0xff] << 8 | AES_SBOX[s0 & 0xff],
        (uint32_t)AES_SBOX[s2 >> 24] << 24 | (uint32_t)AES_SBOX[(s3 >> 16) & 0xff] << 16 | (uint32_t)AES_SBOX[(s0 >> 8) & 0xff] << 8 | AES_SBOX[s1 & 0xff],
        (uint32_t)AES_SBOX[s3 >> 24] << 24 | (uint32_t)AES_SBOX[(s0 >> 16) & 0xff] << 16 | (uint32_t)AES_SBOX[(s1 >> 8) & 0xff] << 8 | AES_SBOX[s2 & 0xff],
    };
    for (int i = 0; i < 4; i++) { uint32_t w = t[i] ^ c->rk[40 + i];
        out[4*i] = w >> 24; out[4*i+1] = w >> 16; out[4*i+2] = w >> 8; out[4*i+3] = w; }
}
static void aes_decrypt(const aes_ctx *c, const uint8_t in[16], uint8_t out[16]) {
    uint8_t s[16];
    for (int i = 0; i < 16; i++) s[i] = in[i];
    for (int r = 10; r >= 0; r--) {
        for (int i = 0; i < 4; i++) { uint32_t w = c->rk[4*r + i];
            s[4*i] ^= w >> 24; s[4*i+1] ^= w >> 16; s[4*i+2] ^= w >> 8; s[4*i+3] ^= w; }
        if (r == 0) break;
        if (r < 10) {   // InvMixColumns, column by column (state is column-major)
            for (int col = 0; col < 4; col++) {
                uint8_t a = s[4*col], b = s[4*col+1], d = s[4*col+2], e = s[4*col+3];
                s[4*col]   = aes_mul(a,14) ^ aes_mul(b,11) ^ aes_mul(d,13) ^ aes_mul(e,9);
                s[4*col+1] = aes_mul(a,9)  ^ aes_mul(b,14) ^ aes_mul(d,11) ^ aes_mul(e,13);
                s[4*col+2] = aes_mul(a,13) ^ aes_mul(b,9)  ^ aes_mul(d,14) ^ aes_mul(e,11);
                s[4*col+3] = aes_mul(a,11) ^ aes_mul(b,13) ^ aes_mul(d,9)  ^ aes_mul(e,14);
            }
        }
        uint8_t t[16];   // InvShiftRows + InvSubBytes
        for (int row = 0; row < 4; row++)
            for (int col = 0; col < 4; col++)
                t[4*col + row] = aes_isbox[s[4*((col - row + 4) % 4) + row]];
        memcpy(s, t, 16);
    }
    memcpy(out, s, 16);
}
// AES-128-CTR over a range whose absolute NCA offset is abs_off: the counter
// block is nonce(8) || big-endian(abs_off / 16), as porter/mount_meta.py's
// _SectionReader (and nsz) build it. abs_off need not be block-aligned.
static void aes_ctr_xor(const aes_ctx *c, const uint8_t nonce[8], uint64_t abs_off, uint8_t *buf, size_t n) {
    uint64_t ctr = abs_off >> 4;
    size_t skip = abs_off & 15, done = 0;
    while (done < n) {
        uint8_t block[16], stream[16];
        memcpy(block, nonce, 8);
        for (int i = 0; i < 8; i++) block[8 + i] = (uint8_t)(ctr >> (56 - 8*i));
        aes_encrypt(c, block, stream);
        size_t take = 16 - skip; if (take > n - done) take = n - done;
        for (size_t i = 0; i < take; i++) buf[done + i] ^= stream[skip + i];
        done += take; skip = 0; ctr++;
    }
}
// One 0x200 sector of an NCA header, Nintendo's AES-XTS tweak: the sector
// number big-endian encrypted with the second half of header_key, GF(2^128)
// multiplication little-endian (porter/mount_meta.py _xts_sector).
static void nca_header_sector(const uint8_t header_key[32], uint64_t sector, const uint8_t *in, uint8_t *out) {
    aes_ctx data, tweak;
    aes_key(&data, header_key);
    aes_key(&tweak, header_key + 16);
    uint8_t t_in[16] = {0}, t[16];
    for (int i = 0; i < 8; i++) t_in[8 + i] = (uint8_t)(sector >> (56 - 8*i));
    aes_encrypt(&tweak, t_in, t);
    // t as a little-endian GF element, multiplied by x each block
    for (int i = 0; i < 0x200; i += 16) {
        uint8_t block[16];
        for (int j = 0; j < 16; j++) block[j] = in[i + j] ^ t[j];
        aes_decrypt(&data, block, block);
        for (int j = 0; j < 16; j++) out[i + j] = block[j] ^ t[j];
        int carry = t[15] >> 7;
        for (int j = 15; j > 0; j--) t[j] = (uint8_t)((t[j] << 1) | (t[j-1] >> 7));
        t[0] = (uint8_t)((t[0] << 1) ^ (carry ? 0x87 : 0));
    }
    wipe(&data, sizeof data); wipe(&tweak, sizeof tweak);
}

// ---- SHA-256 -----------------------------------------------------------------
typedef struct { uint32_t h[8]; uint64_t n; uint8_t buf[64]; unsigned used; } sha256_ctx;
static const uint32_t SHA_K[64] = {
    0x428a2f98,0x71374491,0xb5c0fbcf,0xe9b5dba5,0x3956c25b,0x59f111f1,0x923f82a4,0xab1c5ed5,
    0xd807aa98,0x12835b01,0x243185be,0x550c7dc3,0x72be5d74,0x80deb1fe,0x9bdc06a7,0xc19bf174,
    0xe49b69c1,0xefbe4786,0x0fc19dc6,0x240ca1cc,0x2de92c6f,0x4a7484aa,0x5cb0a9dc,0x76f988da,
    0x983e5152,0xa831c66d,0xb00327c8,0xbf597fc7,0xc6e00bf3,0xd5a79147,0x06ca6351,0x14292967,
    0x27b70a85,0x2e1b2138,0x4d2c6dfc,0x53380d13,0x650a7354,0x766a0abb,0x81c2c92e,0x92722c85,
    0xa2bfe8a1,0xa81a664b,0xc24b8b70,0xc76c51a3,0xd192e819,0xd6990624,0xf40e3585,0x106aa070,
    0x19a4c116,0x1e376c08,0x2748774c,0x34b0bcb5,0x391c0cb3,0x4ed8aa4a,0x5b9cca4f,0x682e6ff3,
    0x748f82ee,0x78a5636f,0x84c87814,0x8cc70208,0x90befffa,0xa4506ceb,0xbef9a3f7,0xc67178f2,
};
#define ROR(x, n) (((x) >> (n)) | ((x) << (32 - (n))))
static void sha256_block(sha256_ctx *c, const uint8_t *p) {
    uint32_t w[64];
    for (int i = 0; i < 16; i++) w[i] = (uint32_t)p[4*i] << 24 | (uint32_t)p[4*i+1] << 16 | (uint32_t)p[4*i+2] << 8 | p[4*i+3];
    for (int i = 16; i < 64; i++) {
        uint32_t s0 = ROR(w[i-15],7) ^ ROR(w[i-15],18) ^ (w[i-15] >> 3);
        uint32_t s1 = ROR(w[i-2],17) ^ ROR(w[i-2],19) ^ (w[i-2] >> 10);
        w[i] = w[i-16] + s0 + w[i-7] + s1;
    }
    uint32_t a=c->h[0],b=c->h[1],d=c->h[3],e=c->h[4],f=c->h[5],g=c->h[6],h=c->h[7],cc=c->h[2];
    for (int i = 0; i < 64; i++) {
        uint32_t s1 = ROR(e,6) ^ ROR(e,11) ^ ROR(e,25);
        uint32_t t1 = h + s1 + ((e & f) ^ (~e & g)) + SHA_K[i] + w[i];
        uint32_t s0 = ROR(a,2) ^ ROR(a,13) ^ ROR(a,22);
        uint32_t t2 = s0 + ((a & b) ^ (a & cc) ^ (b & cc));
        h=g; g=f; f=e; e=d+t1; d=cc; cc=b; b=a; a=t1+t2;
    }
    c->h[0]+=a; c->h[1]+=b; c->h[2]+=cc; c->h[3]+=d; c->h[4]+=e; c->h[5]+=f; c->h[6]+=g; c->h[7]+=h;
}
static void sha256_init(sha256_ctx *c) {
    static const uint32_t h0[8] = {0x6a09e667,0xbb67ae85,0x3c6ef372,0xa54ff53a,0x510e527f,0x9b05688c,0x1f83d9ab,0x5be0cd19};
    memcpy(c->h, h0, sizeof h0); c->n = 0; c->used = 0;
}
static void sha256_update(sha256_ctx *c, const uint8_t *p, size_t n) {
    c->n += n;
    while (n) {
        size_t take = 64 - c->used; if (take > n) take = n;
        memcpy(c->buf + c->used, p, take); c->used += (unsigned)take; p += take; n -= take;
        if (c->used == 64) { sha256_block(c, c->buf); c->used = 0; }
    }
}
static void sha256_final(sha256_ctx *c, uint8_t out[32]) {
    uint64_t bits = c->n * 8;
    uint8_t pad = 0x80; sha256_update(c, &pad, 1); c->n--;   // length counts data only
    pad = 0;
    while (c->used != 56) { sha256_update(c, &pad, 1); c->n--; }
    uint8_t len[8]; for (int i = 0; i < 8; i++) len[i] = (uint8_t)(bits >> (56 - 8*i));
    // feed the length without touching c->n again
    for (int i = 0; i < 8; i++) { c->buf[c->used++] = len[i]; if (c->used == 64) { sha256_block(c, c->buf); c->used = 0; } }
    for (int i = 0; i < 8; i++) { out[4*i] = c->h[i] >> 24; out[4*i+1] = c->h[i] >> 16; out[4*i+2] = c->h[i] >> 8; out[4*i+3] = c->h[i]; }
}
static void sha256(const uint8_t *p, size_t n, uint8_t out[32]) {
    sha256_ctx c; sha256_init(&c); sha256_update(&c, p, n); sha256_final(&c, out);
}

int dm_mount_selftest(char *err, size_t errn) {
    // FIPS-197 Appendix C.1 and FIPS-180-4 examples.
    static const uint8_t key[16] = {0x00,0x01,0x02,0x03,0x04,0x05,0x06,0x07,0x08,0x09,0x0a,0x0b,0x0c,0x0d,0x0e,0x0f};
    static const uint8_t plain[16] = {0x00,0x11,0x22,0x33,0x44,0x55,0x66,0x77,0x88,0x99,0xaa,0xbb,0xcc,0xdd,0xee,0xff};
    static const uint8_t cipher[16] = {0x69,0xc4,0xe0,0xd8,0x6a,0x7b,0x04,0x30,0xd8,0xcd,0xb7,0x80,0x70,0xb4,0xc5,0x5a};
    aes_ctx c; aes_key(&c, key);
    uint8_t out[16];
    aes_encrypt(&c, plain, out);
    if (memcmp(out, cipher, 16)) return fail(err, errn, EIO, "mount selftest: AES-128 encrypt vector mismatch");
    aes_decrypt(&c, cipher, out);
    if (memcmp(out, plain, 16)) return fail(err, errn, EIO, "mount selftest: AES-128 decrypt vector mismatch");
    uint8_t digest[32];
    sha256((const uint8_t *)"abc", 3, digest);
    static const uint8_t abc[32] = {0xba,0x78,0x16,0xbf,0x8f,0x01,0xcf,0xea,0x41,0x41,0x40,0xde,0x5d,0xae,0x22,0x23,
                                    0xb0,0x03,0x61,0xa3,0x96,0x17,0x7a,0x9c,0xb4,0x10,0xff,0x61,0xf2,0x00,0x15,0xad};
    if (memcmp(digest, abc, 32)) return fail(err, errn, EIO, "mount selftest: SHA-256 vector mismatch");
    sha256((const uint8_t *)"", 0, digest);
    static const uint8_t empty[32] = {0xe3,0xb0,0xc4,0x42,0x98,0xfc,0x1c,0x14,0x9a,0xfb,0xf4,0xc8,0x99,0x6f,0xb9,0x24,
                                      0x27,0xae,0x41,0xe4,0x64,0x9b,0x93,0x4c,0xa4,0x95,0x99,0x1b,0x78,0x52,0xb8,0x55};
    if (memcmp(digest, empty, 32)) return fail(err, errn, EIO, "mount selftest: SHA-256 empty vector mismatch");
    return 0;
}

// ---- structures ---------------------------------------------------------------
#define SECTOR 0x200
#define HEADER_SIZE 0xC00
#define NCZ_HEAD 0x4000        // an NCZ's first bytes are the NCA's own (porter/dumps.py)
#define CACHE_BLOCK (256u << 10)
#define MAX_TABLE_BYTES (256ull << 20)

typedef struct { char name[64]; uint8_t key[32]; int len; } key_ent;
typedef struct { char *name; uint64_t off, size; } centry;   // one container entry

typedef struct {
    uint64_t start, end;        // in the (expanded) NCA
    uint8_t fs_type, hash_type, enc_type;
    uint8_t fs_header[SECTOR];
    uint64_t fs_off, fs_size;   // the filesystem inside the section, once opened
    uint8_t key[16], nonce[8];  // section CTR key/nonce, once resolved
    uint32_t generation, secure;  // FsHeader 0x140/0x144 (the CTR upper IV halves)
    int opened;
} section_t;

typedef struct nca {
    int dump;                   // index into dm_mount.dumps
    uint64_t entry_off, entry_size;
    int is_ncz;
    uint64_t nca_size;          // expanded size
    uint8_t content_type, key_generation, key_area_index, distribution;
    uint64_t title_id;
    char *entry_name;           // container entry name (the content ID hex + .nca/.ncz)
    const char *role;           // base/update/dlc/control/meta/other, for the catalogue log
    char reason[96];            // why this NCA was not chosen, when it was not
    uint8_t rights_id[16];
    uint8_t enc_key_area[0x40];
    uint8_t fs_hashes[4][32];
    section_t sec[4];
    // NCZ block table (is_ncz with NCZBLOCK; stream NCZ is refused at open)
    uint32_t ncz_block_size, ncz_nblocks;
    uint64_t ncz_data_off;      // file offset of the first compressed block
    uint64_t *ncz_comp_off;     // nblocks+1 prefix offsets, relative to ncz_data_off
    // NCZ section table: keys in the clear, needed for the encrypted head
    struct { uint64_t off, size; uint32_t crypto; uint8_t key[16], counter[16]; } *ncz_secs;
    int n_ncz_secs;
    int uid;                    // cache key space
} nca_t;

typedef struct { int fd; char *path; centry *entries; int n_entries; } dump_t;
typedef struct { uint8_t rights_id[16]; uint8_t *data; size_t size; } ticket_t;

typedef struct cent {
    uint64_t key;
    uint8_t *data; uint32_t len;
    struct cent *hnext, *lprev, *lnext;
} cent_t;

// One served filesystem layer (Fase 6): the base program, the update
// program (its RomFS is the BKTR virtual section over the base, or a plain
// full RomFS), or one DLC data NCA. The RomFS index tables stay in RAM;
// file bytes are read by ranges from the dump(s) underneath.
typedef struct layer {
    nca_t *nca;
    int romfs_sec, exefs_sec;   // section indices in nca (-1: none)
    uint8_t *dir_table, *file_table;
    uint64_t dir_table_size, file_table_size, romfs_data_off, romfs_size;
    uint64_t n_dirs, n_files;
    struct { char name[64]; uint64_t off, size; } *exefs; int n_exefs;
    // BKTR (AesCtrEx + indirect) virtual RomFS section, update layers only:
    // relocation entries map virtual section offsets onto the patch data
    // (is_patch) or the base section; subsection entries give the CTR
    // generation for each physical patch range. Tables are the bucket
    // trees of the FsHeader patch_info, parsed once at open.
    int bktr;
    struct { uint64_t virt, phys; uint32_t is_patch; } *reloc; int n_reloc;
    struct { uint64_t off; uint32_t generation; uint8_t encrypted; } *subsec; int n_subsec;
    uint64_t virt_size;         // virtual section size (indirect tree end)
    uint64_t phys_data_size;    // patch data size (before the tables)
    struct layer *base;         // the base layer a BKTR section reads through
} layer_t;

struct dm_mount {
    dump_t *dumps; int n_dumps;
    key_ent *keys; int n_keys;
    ticket_t *tickets; int n_tickets;
    nca_t *ncas; int n_ncas, cap_ncas;
    nca_t *program;             // the base program NCA
    layer_t *base_layer;        // base program layer
    layer_t *update_layer;      // update program layer, when given
    layer_t *rom_layer;         // the layer serving rom (update, else base)
    layer_t *exefs_layer;       // the layer serving ExeFS (update, else base)
    int has_update;
    char selection[160];        // how base/update were chosen, for dm_mount_info
    // Rom failure diagnostics: first failures in full, then a summary at
    // powers of two and at close -- never one line per probe.
    pthread_mutex_t fail_mu;
    unsigned long rom_failures;
    char first_fail[512];
    struct { int index; layer_t *layer; } *aoc; int n_aoc;  // DLC by aoc index
    // LRU block cache of decrypted/decompressed plaintext blocks
    pthread_mutex_t cache_mu;
    cent_t *buckets[4096];
    cent_t *lru_head, *lru_tail;
    uint64_t cache_bytes, cache_cap;
    uint64_t cache_hits, cache_misses;
    uint64_t cache_prefetched;  // blocks the prefetch thread filled ahead of the game
    // Sistema Dual Fase 3 sequential prefetch: one background thread, one queued
    // job (the latest sequential read wins), bounded by dm_prefetch_blocks.
    pthread_t pf_thread; int pf_started, pf_stop;
    pthread_mutex_t pf_mu; pthread_cond_t pf_cv;
    struct { nca_t *nca; int sec; uint64_t next_off; int blocks; } pf_job; int pf_queued;
    // sequential-run detection for section_read (guarded by pf_mu)
    nca_t *seq_nca; int seq_sec; uint64_t seq_end; long seq_run;
};

struct dm_mount_file {
    dm_mount *m;
    layer_t *layer;
    char *path;                 // guest path, so a failed read names its file
    uint64_t off;               // offset in the layer's (virtual) RomFS section
    uint64_t size;
};

// Record a failed rom operation (not found, short read, reader error)
// with its file and reason, bounded: the first 8 in full, then one
// summary line at each power of two, and a total at close. A game that
// dereferences null after a failed load (Wonder mounted base-only) must
// leave the failing path in the log, not silence.
static void log_rom_failure(dm_mount *m, const char *op, const char *path,
                            const char *reason, uint64_t off, uint64_t want,
                            long long got, uint64_t size) {
    if (!m) return;
    pthread_mutex_lock(&m->fail_mu);
    unsigned long n = ++m->rom_failures;
    if (n == 1)
        snprintf(m->first_fail, sizeof m->first_fail, "%s %s (%s)",
                 op, path ? path : "?", reason);
    int full = n <= 8, summary = n > 8 && (n & (n - 1)) == 0;
    pthread_mutex_unlock(&m->fail_mu);
    if (full)
        mlog("mount: rom %s failed: %s (%s) off=%llu want=%llu got=%lld size=%llu [rom failure #%lu]",
             op, path ? path : "?", reason, (unsigned long long)off,
             (unsigned long long)want, got, (unsigned long long)size, n);
    else if (summary)
        mlog("mount: rom failure summary: %lu failures so far, latest %s %s (%s) [further failures summarized, not logged one by one]",
             n, op, path ? path : "?", reason);
}

static const uint8_t *find_key(dm_mount *m, const char *name, int len) {
    for (int i = 0; i < m->n_keys; i++)
        if (!strcmp(m->keys[i].name, name) && m->keys[i].len == len) return m->keys[i].key;
    return NULL;
}
// prod.keys -> name/value pairs, as porter/mount_meta.py parse_keys: only
// 16/32-byte hex entries count, names lowercased, values never logged.
static int load_keys(dm_mount *m, const char *path, char *err, size_t errn) {
    FILE *f = fopen(path, "r");
    if (!f) return fail(err, errn, errno, "mount: cannot read prod.keys at %s (%s)", path, strerror(errno));
    char line[512];
    int cap = 0;
    while (fgets(line, sizeof line, f)) {
        char name[64], hex[80];
        if (sscanf(line, " %63[A-Za-z0-9_] = %79[0-9A-Fa-f] ", name, hex) != 2) continue;
        size_t hl = strlen(hex);
        if (hl != 32 && hl != 64) continue;
        if (m->n_keys == cap) {
            cap = cap ? cap * 2 : 64;
            key_ent *p = realloc(m->keys, (size_t)cap * sizeof *p);
            if (!p) { fclose(f); return fail(err, errn, ENOMEM, "mount: out of memory reading prod.keys"); }
            m->keys = p;
        }
        key_ent *e = &m->keys[m->n_keys];
        for (char *p = name; *p; p++) if (*p >= 'A' && *p <= 'Z') *p += 32;
        snprintf(e->name, sizeof e->name, "%s", name);
        e->len = (int)hl / 2;
        for (int i = 0; i < e->len; i++) {
            unsigned v; sscanf(hex + 2*i, "%2x", &v); e->key[i] = (uint8_t)v;
        }
        m->n_keys++;
    }
    fclose(f);
    return 0;
}

static int pread_full(int fd, void *buf, size_t n, uint64_t off) {
    uint8_t *p = buf; size_t done = 0;
    while (done < n) {
        ssize_t r = pread(fd, p + done, n - done, (off_t)(off + done));
        if (r < 0 && errno == EINTR) continue;
        if (r <= 0) return -1;
        done += (size_t)r;
    }
    return 0;
}

// PFS0/HFS0 table at `at` (entry size 0x18 / 0x40), as porter/dumps.py _fs.
static int read_fs_table(int fd, uint64_t at, int esize, centry **out, int *n_out,
                         char *err, size_t errn, const char *path) {
    uint8_t head[16];
    if (pread_full(fd, head, sizeof head, at)) return fail(err, errn, EIO, "mount: %s ends inside its container table", path);
    if (memcmp(head, "PFS0", 4) && memcmp(head, "HFS0", 4))
        return fail(err, errn, EINVAL, "mount: no PFS0/HFS0 at %#llx of %s", (unsigned long long)at, path);
    uint32_t n = rd32(head + 4), st = rd32(head + 8);
    if (n > 100000 || st > (64u << 20)) return fail(err, errn, EINVAL, "mount: implausible container table in %s (%u entries)", path, n);
    uint8_t *ent = malloc((size_t)n * esize + st + 1);
    if (!ent) return fail(err, errn, ENOMEM, "mount: out of memory");
    if (pread_full(fd, ent, (size_t)n * esize + st, at + 16)) { free(ent); return fail(err, errn, EIO, "mount: %s ends inside its container table", path); }
    const char *strs = (const char *)ent + (size_t)n * esize;
    uint64_t data = at + 16 + (uint64_t)n * esize + st;
    centry *entries = calloc(n ? n : 1, sizeof *entries);
    if (!entries) { free(ent); return fail(err, errn, ENOMEM, "mount: out of memory"); }
    for (uint32_t i = 0; i < n; i++) {
        const uint8_t *e = ent + (size_t)i * esize;
        uint64_t off = rd64(e), size = rd64(e + 8);
        uint32_t name_off = rd32(e + 16);
        if (name_off > st) {
            for (uint32_t j = 0; j < i; j++) free(entries[j].name);
            free(entries); free(ent);
            return fail(err, errn, EINVAL, "mount: container name past its string table in %s", path);
        }
        const char *name = st ? strs + name_off : "";
        size_t maxlen = st ? st - name_off : 0, len = 0;
        while (len < maxlen && name[len]) len++;
        entries[i].name = strndup(name, len);
        if (!entries[i].name) {
            for (uint32_t j = 0; j < i; j++) free(entries[j].name);
            free(entries); free(ent);
            return fail(err, errn, ENOMEM, "mount: out of memory");
        }
        entries[i].off = data + off;
        entries[i].size = size;
    }
    free(ent);
    *out = entries; *n_out = (int)n;
    return 0;
}
// A dump's entries: NSP/NSZ = PFS0; XCI/XCZ = the secure partition's HFS0,
// pointed to by the card header (porter/dumps.py entries).
static int read_container(dump_t *d, char *err, size_t errn) {
    uint8_t magic[4];
    if (pread_full(d->fd, magic, 4, 0)) return fail(err, errn, EIO, "mount: %s is empty or unreadable", d->path);
    if (!memcmp(magic, "PFS0", 4)) return read_fs_table(d->fd, 0, 0x18, &d->entries, &d->n_entries, err, errn, d->path);
    for (uint64_t card = 0; card <= 0x1000; card += 0x1000) {
        uint8_t head[0x138];
        if (pread_full(d->fd, head, sizeof head, card)) continue;
        if (memcmp(head + 0x100, "HEAD", 4)) continue;
        uint64_t root = card + rd64(head + 0x130);
        centry *parts = NULL; int nparts = 0;
        if (read_fs_table(d->fd, root, 0x40, &parts, &nparts, err, errn, d->path)) return -1;
        int rc = -1;
        for (int i = 0; i < nparts; i++)
            if (!strcmp(parts[i].name, "secure")) {
                rc = read_fs_table(d->fd, parts[i].off, 0x40, &d->entries, &d->n_entries, err, errn, d->path);
                break;
            }
        for (int i = 0; i < nparts; i++) free(parts[i].name);
        free(parts);
        if (rc == 0) return 0;
        if (d->entries) return -1;   // the secure table itself failed; err says why
        return fail(err, errn, EINVAL, "mount: no secure partition in %s", d->path);
    }
    return fail(err, errn, EINVAL, "mount: %s is neither an NSP (PFS0) nor an XCI (no card header)", d->path);
}
static int ends_with_ci(const char *s, const char *suffix) {
    size_t a = strlen(s), b = strlen(suffix);
    if (a < b) return 0;
    for (size_t i = 0; i < b; i++) {
        char x = s[a - b + i], y = suffix[i];
        if (x >= 'A' && x <= 'Z') x += 32;
        if (x != y) return 0;
    }
    return 1;
}
static int hex_bytes(const char *s, int nchars, uint8_t *out) {
    for (int i = 0; i < nchars / 2; i++) {
        unsigned v; char tmp[3] = {s[2*i], s[2*i+1], 0};
        char *end; v = strtoul(tmp, &end, 16);
        if (*end) return -1;
        out[i] = (uint8_t)v;
    }
    return 0;
}

// Decrypt and parse one NCA header (the first 0xC00 bytes, raw in the dump
// for both .nca and .ncz). Returns 1 when it is a readable NCA, 0 when the
// magic does not decrypt (not an NCA, or the wrong header_key).
static int parse_nca_header(dm_mount *m, nca_t *nca, const uint8_t raw[HEADER_SIZE]) {
    const uint8_t *header_key = find_key(m, "header_key", 32);
    if (!header_key) return 0;
    uint8_t plain[HEADER_SIZE];
    nca_header_sector(header_key, 1, raw + SECTOR, plain + SECTOR);
    if (memcmp(plain + SECTOR, "NCA3", 4) && memcmp(plain + SECTOR, "NCA2", 4)) return 0;
    int nca3 = !memcmp(plain + SECTOR, "NCA3", 4);
    nca_header_sector(header_key, 0, raw, plain);
    for (int i = 2; i < 6; i++)
        nca_header_sector(header_key, nca3 ? (uint64_t)i : 0, raw + i * SECTOR, plain + i * SECTOR);
    nca->distribution = plain[0x204];   // 0=Download, 1=GameCard
    nca->content_type = plain[0x205];
    nca->key_area_index = plain[0x207];
    nca->title_id = rd64(plain + 0x210);
    int gen_old = plain[0x206], gen = plain[0x220];
    nca->key_generation = (uint8_t)(gen_old > gen ? gen_old : gen);
    memcpy(nca->rights_id, plain + 0x230, 16);
    memcpy(nca->fs_hashes, plain + 0x280, sizeof nca->fs_hashes);
    memcpy(nca->enc_key_area, plain + 0x300, 0x40);
    for (int i = 0; i < 4; i++) {
        nca->sec[i].start = (uint64_t)rd32(plain + 0x240 + i * 0x10) * SECTOR;
        nca->sec[i].end = (uint64_t)rd32(plain + 0x244 + i * 0x10) * SECTOR;
        memcpy(nca->sec[i].fs_header, plain + 0x400 + i * SECTOR, SECTOR);
        nca->sec[i].fs_type = nca->sec[i].fs_header[2];
        nca->sec[i].hash_type = nca->sec[i].fs_header[3];
        nca->sec[i].enc_type = nca->sec[i].fs_header[4];
    }
    return 1;
}
// An NCZ's section table and block table (porter/dumps.py _ncz_head). A
// stream NCZ (no NCZBLOCK) cannot be read by ranges: refused by name.
static int parse_ncz_head(dm_mount *m, nca_t *nca, char *err, size_t errn) {
    dump_t *d = &m->dumps[nca->dump];
    uint8_t head[16];
    if (pread_full(d->fd, head, sizeof head, nca->entry_off + NCZ_HEAD) || memcmp(head, "NCZSECTN", 8))
        return fail(err, errn, EINVAL, "mount: %s holds an .ncz with no NCZSECTN table (damaged?)", d->path);
    uint64_t n = rd64(head + 8);
    if (n > 64) return fail(err, errn, EINVAL, "mount: implausible NCZ section count %llu in %s", (unsigned long long)n, d->path);
    nca->ncz_secs = calloc(n ? n : 1, sizeof *nca->ncz_secs);
    if (!nca->ncz_secs) return fail(err, errn, ENOMEM, "mount: out of memory");
    nca->n_ncz_secs = (int)n;
    for (uint64_t i = 0; i < n; i++) {
        uint8_t e[0x40];
        if (pread_full(d->fd, e, sizeof e, nca->entry_off + NCZ_HEAD + 16 + i * 0x40))
            return fail(err, errn, EIO, "mount: %s ends inside an NCZ section table", d->path);
        nca->ncz_secs[i].off = rd64(e);
        nca->ncz_secs[i].size = rd64(e + 8);
        nca->ncz_secs[i].crypto = (uint32_t)rd64(e + 16);
        memcpy(nca->ncz_secs[i].key, e + 0x20, 16);
        memcpy(nca->ncz_secs[i].counter, e + 0x30, 16);
    }
    uint64_t at = nca->entry_off + NCZ_HEAD + 16 + n * 0x40;
    uint8_t block[24];
    if (pread_full(d->fd, block, sizeof block, at) || memcmp(block, "NCZBLOCK", 8))
        return fail(err, errn, EOPNOTSUPP,
                    "mount: %s is a stream-compressed NCZ (no block table), which cannot be read by ranges; "
                    "recompress it with a current nsz (block mode) or decompress it to NSP first", d->path);
    unsigned exp = block[11];
    uint32_t nblocks = rd32(block + 12);
    uint64_t expanded = rd64(block + 16);
    if (exp < 14 || exp > 24)
        return fail(err, errn, EINVAL, "mount: NCZBLOCK block size 2^%u in %s is outside what the mount reads (2^14..2^24)", exp, d->path);
    if (expanded > UINT64_MAX - NCZ_HEAD)
        return fail(err, errn, EINVAL, "mount: NCZ expanded size overflows in %s", d->path);
    nca->ncz_block_size = 1u << exp;
    nca->ncz_nblocks = nblocks;
    nca->nca_size = NCZ_HEAD + expanded;
    nca->ncz_comp_off = malloc(((size_t)nblocks + 1) * sizeof(uint64_t));
    if (!nca->ncz_comp_off) return fail(err, errn, ENOMEM, "mount: out of memory");
    nca->ncz_comp_off[0] = 0;
    for (uint32_t i = 0; i < nblocks; i++) {
        uint8_t sz[4];
        if (pread_full(d->fd, sz, 4, at + 24 + (uint64_t)i * 4)) { free(nca->ncz_comp_off); nca->ncz_comp_off = NULL;
            return fail(err, errn, EIO, "mount: %s ends inside an NCZ block table", d->path); }
        if (rd32(sz) > UINT64_MAX - nca->ncz_comp_off[i]) { free(nca->ncz_comp_off); nca->ncz_comp_off = NULL;
            return fail(err, errn, EINVAL, "mount: NCZ block sizes overflow in %s", d->path); }
        nca->ncz_comp_off[i + 1] = nca->ncz_comp_off[i] + rd32(sz);
    }
    nca->ncz_data_off = at + 24 + (uint64_t)nblocks * 4;
    if (nca->ncz_comp_off[nblocks] > nca->entry_size ||
        nca->ncz_data_off - nca->entry_off > nca->entry_size - nca->ncz_comp_off[nblocks])
        return fail(err, errn, EINVAL, "mount: NCZ blocks run past their entry in %s (damaged dump?)", d->path);
    return 0;
}
// Catalogue every readable NCA and ticket in the dumps given.
static int catalogue(dm_mount *m, char *err, size_t errn) {
    int unreadable = 0;
    char first_ncz_err[512] = "";
    for (int di = 0; di < m->n_dumps; di++) {
        dump_t *d = &m->dumps[di];
        for (int i = 0; i < d->n_entries; i++) {
            centry *e = &d->entries[i];
            if (ends_with_ci(e->name, ".tik")) {
                ticket_t *t = realloc(m->tickets, (size_t)(m->n_tickets + 1) * sizeof *t);
                if (!t) return fail(err, errn, ENOMEM, "mount: out of memory");
                m->tickets = t;
                ticket_t *tk = &m->tickets[m->n_tickets];
                if (e->size > 0x1000) continue;
                tk->data = malloc(e->size ? (size_t)e->size : 1);
                tk->size = (size_t)e->size;
                if (!tk->data || pread_full(d->fd, tk->data, tk->size, e->off)) { free(tk->data); continue; }
                // rights_id lives in the ticket body at 0x2a0 (nx_extract);
                // the hex filename is only a fallback for a renamed ticket.
                if (tk->size >= 0x2b0) memcpy(tk->rights_id, tk->data + 0x2a0, 16);
                int zero = 1;
                for (int k = 0; k < 16; k++) if (tk->rights_id[k]) zero = 0;
                if (zero && hex_bytes(e->name, 32, tk->rights_id)) { free(tk->data); continue; }
                m->n_tickets++;
                continue;
            }
            int is_ncz = ends_with_ci(e->name, ".ncz");
            if (!is_ncz && !ends_with_ci(e->name, ".nca")) continue;
            if (e->size < HEADER_SIZE) { unreadable++; continue; }
            uint8_t raw[HEADER_SIZE];
            if (pread_full(d->fd, raw, sizeof raw, e->off)) { unreadable++; continue; }
            if (m->n_ncas == m->cap_ncas) {
                m->cap_ncas = m->cap_ncas ? m->cap_ncas * 2 : 16;
                nca_t *p = realloc(m->ncas, (size_t)m->cap_ncas * sizeof *p);
                if (!p) return fail(err, errn, ENOMEM, "mount: out of memory");
                m->ncas = p;
            }
            nca_t *nca = &m->ncas[m->n_ncas];
            memset(nca, 0, sizeof *nca);
            nca->dump = di; nca->entry_off = e->off; nca->entry_size = e->size;
            nca->is_ncz = is_ncz; nca->nca_size = e->size; nca->uid = m->n_ncas + 1;
            nca->entry_name = strdup(e->name);
            if (!nca->entry_name || !parse_nca_header(m, nca, raw)) {
                free(nca->entry_name); nca->entry_name = NULL;
                unreadable++; continue;
            }
            m->n_ncas++;
            if (is_ncz) {
                char ncz_err[512] = "";
                if (parse_ncz_head(m, nca, ncz_err, sizeof ncz_err)) {
                    // An unreadable NCZ (stream form, damaged) that may
                    // never be chosen must not abort the whole mount.
                    mlog("mount: skipping %s: %s", e->name, ncz_err);
                    if (!first_ncz_err[0]) snprintf(first_ncz_err, sizeof first_ncz_err, "%s", ncz_err);
                    free(nca->entry_name); free(nca->ncz_secs); free(nca->ncz_comp_off);
                    memset(nca, 0, sizeof *nca);
                    m->n_ncas--; unreadable++;
                    continue;
                }
            }
        }
    }
    if (unreadable && m->n_ncas)
        mlog("mount: %d NCA entr%s could not be read and were skipped", unreadable, unreadable == 1 ? "y" : "ies");
    if (!m->n_ncas) {
        if (first_ncz_err[0]) return fail(err, errn, EOPNOTSUPP, "%s", first_ncz_err);
        return fail(err, errn, EINVAL,
                    "mount: no NCA header could be read in the dump(s) given (%d unreadable entr%s) -- "
                    "is the header_key in prod.keys the right one?", unreadable, unreadable == 1 ? "y" : "ies");
    }
    return 0;
}

// ---- block cache + plaintext reads ---------------------------------------------
// A cached block is plaintext: for a plain NCA, a 256 KiB slice of the NCA
// with the requested section's part CTR-decrypted; for an NCZ, one
// decompressed block (already plaintext past the 0x4000 head). The fill runs outside the cache lock (Sistema Dual Fase 3, so the prefetch
// thread's fills never stall the game's reads); insertion, LRU order, eviction
// and the copy out stay under it, so no reader can see a half-filled or
// half-evicted block.
typedef int (*fill_fn)(dm_mount *m, void *ctx, uint8_t **out, uint32_t *len);
static cent_t *cache_find(dm_mount *m, uint64_t key) {   // under cache_mu
    for (cent_t *c = m->buckets[(key ^ key >> 23) % 4096]; c; c = c->hnext)
        if (c->key == key) return c;
    return NULL;
}
static void cache_touch(dm_mount *m, cent_t *c) {   // under cache_mu: move to MRU
    if (c == m->lru_head) return;
    if (c->lprev) c->lprev->lnext = c->lnext;
    if (c->lnext) c->lnext->lprev = c->lprev; else m->lru_tail = c->lprev;
    c->lprev = NULL; c->lnext = m->lru_head;
    if (m->lru_head) m->lru_head->lprev = c;
    m->lru_head = c;
    if (!m->lru_tail) m->lru_tail = c;
}
static int cache_read(dm_mount *m, uint64_t key, uint32_t off_in_block, void *buf, size_t n,
                      fill_fn fill, void *ctx) {
    pthread_mutex_lock(&m->cache_mu);
    cent_t *c = cache_find(m, key);
    if (c) { m->cache_hits++; cache_touch(m, c); }
    else m->cache_misses++;
    pthread_mutex_unlock(&m->cache_mu);
    if (!c) {
        // The fill (dump read + decrypt/decompress) runs WITHOUT the cache lock
        // (Sistema Dual Fase 3): a prefetch fill must not stall the game's own
        // reads, and two readers missing the same block fill it twice and keep
        // one -- the bytes are identical, the loser is freed.
        uint8_t *data = NULL; uint32_t len = 0;
        if (fill(m, ctx, &data, &len)) return -1;
        cent_t *nc = malloc(sizeof *nc);
        if (!nc) { free(data); errno = ENOMEM; return -1; }
        nc->key = key; nc->data = data; nc->len = len;
        nc->hnext = NULL; nc->lprev = nc->lnext = NULL;
        pthread_mutex_lock(&m->cache_mu);
        c = cache_find(m, key);
        if (c) { free(nc->data); free(nc); cache_touch(m, c); }
        else {
            c = nc;
            cent_t **slot = &m->buckets[(key ^ key >> 23) % 4096];
            c->hnext = *slot; *slot = c;
            c->lnext = m->lru_head;
            if (m->lru_head) m->lru_head->lprev = c;
            m->lru_head = c;
            if (!m->lru_tail) m->lru_tail = c;
            m->cache_bytes += len;
            while (m->cache_bytes > m->cache_cap && m->lru_tail && m->lru_tail != c) {
                cent_t *victim = m->lru_tail;
                m->lru_tail = victim->lprev;
                if (m->lru_tail) m->lru_tail->lnext = NULL; else m->lru_head = NULL;
                cent_t **vs = &m->buckets[(victim->key ^ victim->key >> 23) % 4096];
                while (*vs && *vs != victim) vs = &(*vs)->hnext;
                if (*vs) *vs = victim->hnext;
                m->cache_bytes -= victim->len;
                free(victim->data); free(victim);
            }
        }
        pthread_mutex_unlock(&m->cache_mu);
    }
    // Copy out under the lock: another thread's eviction must not free the
    // block mid-copy. (The entry found above may have been evicted since;
    // re-find it, and if it is gone the read simply retries through the fill
    // path by recursing once -- bounded, because the retry inserts it as MRU.)
    pthread_mutex_lock(&m->cache_mu);
    c = cache_find(m, key);
    if (!c) { pthread_mutex_unlock(&m->cache_mu); return cache_read(m, key, off_in_block, buf, n, fill, ctx); }
    cache_touch(m, c);
    if (off_in_block >= c->len) { pthread_mutex_unlock(&m->cache_mu); errno = EIO; return -1; }
    if (n > c->len - off_in_block) n = c->len - off_in_block;
    memcpy(buf, c->data + off_in_block, n);
    pthread_mutex_unlock(&m->cache_mu);
    return (int)n;
}
typedef struct { nca_t *nca; int sec; uint64_t block_off; layer_t *bktr; } plain_fill_ctx;
// Fill one 256 KiB plaintext block of a plain NCA (or an NCZ's encrypted
// head): raw bytes from the dump, with the part inside the section decrypted.
static int fill_plain_block(dm_mount *m, void *vctx, uint8_t **out, uint32_t *len) {
    plain_fill_ctx *ctx = vctx;
    nca_t *nca = ctx->nca;
    section_t *sec = &nca->sec[ctx->sec];
    dump_t *d = &m->dumps[nca->dump];
    uint64_t raw_off = ctx->bktr ? sec->start + ctx->block_off : ctx->block_off;
    if (raw_off > nca->nca_size) { errno = EIO; return -1; }
    uint64_t want = CACHE_BLOCK;
    if (want > nca->nca_size - raw_off) want = nca->nca_size - raw_off;
    if (nca->is_ncz && raw_off < NCZ_HEAD && want > NCZ_HEAD - raw_off) want = NCZ_HEAD - raw_off;
    if (nca->is_ncz && raw_off >= NCZ_HEAD) want = 0;
    uint8_t *data = malloc(CACHE_BLOCK);
    if (!data) { errno = ENOMEM; return -1; }
    memset(data, 0, CACHE_BLOCK);
    if (want && pread_full(d->fd, data, (size_t)want, nca->entry_off + raw_off)) {
        free(data); errno = EIO;
        mlog("mount: reading %s at %#llx failed (%s) -- the dump file moved or the storage dropped it?",
             d->path, (unsigned long long)(nca->entry_off + raw_off), strerror(errno));
        return -1;
    }
    // Decrypt the intersection with the section. A plain NCA uses the
    // resolved section key; an NCZ head uses the clear key/counter of the
    // NCZ section table (the bytes before 0x4000 stayed encrypted there).
    // A BKTR patch block (ctx->bktr, block_off section-relative physical)
    // decrypts per subsection: nonce BE(secure) || BE(subsection
    // generation), counter from the absolute NCA offset, as Horizon's
    // AesCtrCounterExtendedStorage builds it; a subsection marked
    // not-encrypted stays as it is.
    if (ctx->bktr) {
        uint64_t lo = ctx->block_off, hi = lo + CACHE_BLOCK;
        if (hi > ctx->bktr->phys_data_size) hi = ctx->bktr->phys_data_size;
        for (int i = 0; i < ctx->bktr->n_subsec && lo < hi; i++) {
            uint64_t so = ctx->bktr->subsec[i].off;
            uint64_t se = i + 1 < ctx->bktr->n_subsec ? ctx->bktr->subsec[i + 1].off
                                                      : ctx->bktr->phys_data_size;
            uint64_t a = lo > so ? lo : so, b = hi < se ? hi : se;
            if (a >= b || !ctx->bktr->subsec[i].encrypted) continue;
            uint8_t nonce[8] = {sec->secure >> 24, sec->secure >> 16, sec->secure >> 8, sec->secure,
                                ctx->bktr->subsec[i].generation >> 24, ctx->bktr->subsec[i].generation >> 16,
                                ctx->bktr->subsec[i].generation >> 8, ctx->bktr->subsec[i].generation};
            aes_ctx c; aes_key(&c, sec->key);
            aes_ctr_xor(&c, nonce, sec->start + a, data + (a - ctx->block_off), (size_t)(b - a));
            wipe(&c, sizeof c);
        }
        *out = data; *len = CACHE_BLOCK;
        return 0;
    }
    uint64_t lo = ctx->block_off > sec->start ? ctx->block_off : sec->start;
    uint64_t hi = ctx->block_off + CACHE_BLOCK < sec->end ? ctx->block_off + CACHE_BLOCK : sec->end;
    if (lo < hi && (sec->enc_type == 3 || sec->enc_type == 4)) {
        if (nca->is_ncz) {
            for (int i = 0; i < nca->n_ncz_secs; i++) {
                uint64_t so = nca->ncz_secs[i].off, se = so + nca->ncz_secs[i].size;
                uint64_t a = lo > so ? lo : so, b = hi < se ? hi : se;
                if (a < b && (nca->ncz_secs[i].crypto == 3 || nca->ncz_secs[i].crypto == 4)) {
                    aes_ctx c; aes_key(&c, nca->ncz_secs[i].key);
                    aes_ctr_xor(&c, nca->ncz_secs[i].counter, a, data + (a - ctx->block_off), (size_t)(b - a));
                    wipe(&c, sizeof c);
                }
            }
        } else {
            aes_ctx c; aes_key(&c, sec->key);
            aes_ctr_xor(&c, sec->nonce, lo, data + (lo - ctx->block_off), (size_t)(hi - lo));
            wipe(&c, sizeof c);
        }
    }
    *out = data; *len = CACHE_BLOCK;
    return 0;
}
typedef struct { nca_t *nca; uint32_t block; } ncz_fill_ctx;
static int fill_ncz_block(dm_mount *m, void *vctx, uint8_t **out, uint32_t *len) {
    ncz_fill_ctx *ctx = vctx;
    nca_t *nca = ctx->nca;
    if (ctx->block >= nca->ncz_nblocks) { errno = EIO; return -1; }
    dump_t *d = &m->dumps[nca->dump];
    uint64_t comp_off = nca->ncz_comp_off[ctx->block];
    uint64_t comp_len = nca->ncz_comp_off[ctx->block + 1] - comp_off;
    uint64_t plain_off = NCZ_HEAD + (uint64_t)ctx->block * nca->ncz_block_size;
    uint32_t want = nca->ncz_block_size;
    if (plain_off + want > nca->nca_size) want = (uint32_t)(nca->nca_size - plain_off);
    uint8_t *data = malloc(nca->ncz_block_size);
    uint8_t *comp = malloc(comp_len ? (size_t)comp_len : 1);
    if (!data || !comp) { free(data); free(comp); errno = ENOMEM; return -1; }
    int bad = pread_full(d->fd, comp, (size_t)comp_len, nca->ncz_data_off + comp_off);
    if (!bad && comp_len >= want) memcpy(data, comp, want);   // stored as it is (nsz: compression did not help; porter/dumps.py _Blocks takes len >= want as stored)
    else if (!bad) {
        size_t r = ZSTD_decompress(data, want, comp, (size_t)comp_len);
        if (ZSTD_isError(r) || r != want) {
            mlog("mount: an NCZ block of %s does not decompress (%s) -- a damaged dump",
                 d->path, ZSTD_isError(r) ? ZSTD_getErrorName(r) : "short block");
            bad = 1;
        }
    }
    free(comp);
    if (bad) { free(data); errno = EIO; return -1; }
    *out = data; *len = want;
    return 0;
}
// Read plaintext of one section at an absolute NCA offset. The caller has
// bounds-checked against the section; short only on a real I/O failure (-1).
static int section_block_read(dm_mount *m, nca_t *nca, int sec_idx, uint64_t at,
                              void *buf, size_t n) {
    int got;
    if (nca->is_ncz && at >= NCZ_HEAD) {
        uint32_t block = (uint32_t)((at - NCZ_HEAD) / nca->ncz_block_size);
        uint32_t in = (uint32_t)((at - NCZ_HEAD) % nca->ncz_block_size);
        size_t take = nca->ncz_block_size - in; if (take > n) take = n;
        ncz_fill_ctx ctx = {nca, block};
        uint64_t key = (uint64_t)nca->uid << 40 | 0xFEull << 32 | block;
        got = cache_read(m, key, in, buf, take, fill_ncz_block, &ctx);
    } else {
        uint64_t block_off = at & ~(uint64_t)(CACHE_BLOCK - 1);
        uint32_t in = (uint32_t)(at - block_off);
        size_t take = CACHE_BLOCK - in; if (take > n) take = n;
        if (nca->is_ncz && at + take > NCZ_HEAD) take = (size_t)(NCZ_HEAD - at);
        plain_fill_ctx ctx = {nca, sec_idx, block_off, NULL};
        uint64_t key = (uint64_t)nca->uid << 40 | (uint64_t)sec_idx << 32 | (uint32_t)(block_off / CACHE_BLOCK);
        got = cache_read(m, key, in, buf, take, fill_plain_block, &ctx);
    }
    return got;
}
// Sistema Dual Fase 3: the prefetch thread. It fills the blocks after a proven
// sequential read into the same LRU cache (ordinary entries: evictable, and a
// later game read of one is a hit). One job at a time, the latest wins; the
// thermal governor is re-checked between blocks and stops the job at SEVERE+.
// It never reads for the game and never delays it: fills run outside cache_mu.
static void *prefetch_main(void *arg) {
    dm_mount *m = arg;
    pthread_setname_np(pthread_self(), "mount prefetch");
    for (;;) {
        pthread_mutex_lock(&m->pf_mu);
        while (!m->pf_queued && !m->pf_stop) pthread_cond_wait(&m->pf_cv, &m->pf_mu);
        if (m->pf_stop) { pthread_mutex_unlock(&m->pf_mu); return NULL; }
        nca_t *nca = m->pf_job.nca; int sec = m->pf_job.sec;
        uint64_t at = m->pf_job.next_off; int blocks = m->pf_job.blocks;
        m->pf_queued = 0;
        pthread_mutex_unlock(&m->pf_mu);
        section_t *section = &nca->sec[sec];
        for (int i = 0; i < blocks; i++) {
            if (!dm_background_allowed(dm_thermal_status())) break;
            pthread_mutex_lock(&m->pf_mu); int stop = m->pf_stop; pthread_mutex_unlock(&m->pf_mu);
            if (stop) return NULL;
            if (at >= section->end || at >= nca->nca_size) break;
            uint8_t byte;
            if (section_block_read(m, nca, sec, at, &byte, 1) <= 0) break;
            m->cache_prefetched++;
            uint64_t step = nca->is_ncz && at >= NCZ_HEAD ? nca->ncz_block_size : CACHE_BLOCK;
            at = (at / step + 1) * step;
            if (nca->is_ncz && at < NCZ_HEAD && at + CACHE_BLOCK > NCZ_HEAD) at = NCZ_HEAD;
        }
    }
}
static void prefetch_queue(dm_mount *m, nca_t *nca, int sec_idx, uint64_t end_off, long run) {
    const char *e = getenv("DM_MOUNT_PREFETCH");
    int on = !(e && !strcmp(e, "0"));
    int blocks = dm_prefetch_blocks(dm_thermal_status(), on, run);
    if (!blocks) return;
    pthread_mutex_lock(&m->pf_mu);
    if (!m->pf_started && !m->pf_stop) {
        if (!pthread_create(&m->pf_thread, NULL, prefetch_main, m)) m->pf_started = 1;
    }
    if (m->pf_started) {
        m->pf_job.nca = nca; m->pf_job.sec = sec_idx;
        m->pf_job.next_off = end_off; m->pf_job.blocks = blocks;
        m->pf_queued = 1;
        pthread_cond_signal(&m->pf_cv);
    }
    pthread_mutex_unlock(&m->pf_mu);
}
static ssize_t section_read(dm_mount *m, nca_t *nca, int sec_idx, uint64_t abs_off, void *buf, size_t n) {
    uint8_t *p = buf; size_t done = 0;
    while (done < n) {
        int got = section_block_read(m, nca, sec_idx, abs_off + done, p + done, n - done);
        if (got <= 0) return -1;
        done += (size_t)got;
    }
    // Sequential-run detection: a read starting where the last one ended, in
    // the same section, extends the run; anything else restarts it. The
    // prefetch window itself is dm_perf_policy.h's decision.
    pthread_mutex_lock(&m->pf_mu);
    long run = (m->seq_nca == nca && m->seq_sec == sec_idx && m->seq_end == abs_off)
               ? m->seq_run + 1 : 1;
    m->seq_nca = nca; m->seq_sec = sec_idx; m->seq_end = abs_off + n; m->seq_run = run;
    pthread_mutex_unlock(&m->pf_mu);
    prefetch_queue(m, nca, sec_idx, abs_off + n, run);
    return (ssize_t)done;
}

// Read a layer's RomFS section at a section-relative (virtual, for BKTR)
// offset. Plain layers are one physical section read; a BKTR layer walks
// the relocation entries: patch ranges come from the update's own physical
// data (AesCtrEx-decrypted per subsection, or plaintext inside an NCZ),
// original ranges from the base layer's section at the same kind of
// offset -- the precedence Horizon itself applies, so the update's files
// win and untouched base files read from the base dump.
static ssize_t layer_read(dm_mount *m, layer_t *layer, uint64_t off, void *buf, size_t n) {
    section_t *sec = &layer->nca->sec[layer->romfs_sec];
    if (!layer->bktr)
        return section_read(m, layer->nca, layer->romfs_sec, sec->start + off, buf, n);
    uint8_t *p = buf; size_t done = 0;
    while (done < n) {
        uint64_t at = off + done;
        if (at >= layer->virt_size) { errno = EIO; return -1; }
        // Last relocation entry with virt <= at (entries are sorted).
        int lo = 0, hi = layer->n_reloc - 1, idx = -1;
        while (lo <= hi) {
            int mid = (lo + hi) / 2;
            if (layer->reloc[mid].virt <= at) { idx = mid; lo = mid + 1; } else hi = mid - 1;
        }
        if (idx < 0) { errno = EIO; return -1; }
        uint64_t phys = layer->reloc[idx].phys + (at - layer->reloc[idx].virt);
        uint64_t end = idx + 1 < layer->n_reloc ? layer->reloc[idx + 1].virt : layer->virt_size;
        size_t take = n - done;
        if (take > end - at) take = (size_t)(end - at);
        ssize_t r;
        if (layer->reloc[idx].is_patch) {
            if (phys + take > layer->phys_data_size) { errno = EIO; return -1; }
            if (layer->nca->is_ncz) {
                // Inside an NCZ the expanded section is plaintext already.
                r = section_read(m, layer->nca, layer->romfs_sec, sec->start + phys, p + done, take);
            } else {
                size_t got = 0;
                while (got < take) {
                    uint64_t block_off = (phys + got) & ~(uint64_t)(CACHE_BLOCK - 1);
                    uint32_t in = (uint32_t)(phys + got - block_off);
                    size_t t2 = CACHE_BLOCK - in; if (t2 > take - got) t2 = take - got;
                    plain_fill_ctx ctx = {layer->nca, layer->romfs_sec, block_off, layer};
                    uint64_t key = (uint64_t)layer->nca->uid << 40 |
                                   (uint64_t)(layer->romfs_sec | 0x80) << 32 |
                                   (uint32_t)(block_off / CACHE_BLOCK);
                    int g = cache_read(m, key, in, p + done + got, t2, fill_plain_block, &ctx);
                    if (g <= 0) return -1;
                    got += (size_t)g;
                }
                r = (ssize_t)take;
            }
        } else {
            if (!layer->base) { errno = EIO; return -1; }
            r = layer_read(m, layer->base, phys, p + done, take);
        }
        if (r < 0) return -1;
        done += (size_t)r;
    }
    return (ssize_t)done;
}

// ---- section keys ---------------------------------------------------------------
// Candidate CTR keys for a section, best first, as porter/mount_meta.py
// resolves them: the key area's slot 2 decrypted with key_area_key_*, or a
// common ticket's title key decrypted with titlekek_*. The generation suffix
// is generation-1 (prod.keys names derived keys by master key); the other
// suffix is tried too and the section's own hashes/magic decide. A missing
// entry is named, never valued.
typedef struct { uint8_t key[16]; } key_cand;
static int generation_candidates(int generation, int out[2]) {
    out[0] = generation <= 1 ? 0 : generation - 1;
    if (generation == out[0]) return 1;
    out[1] = generation;
    return 2;
}
static int section_key_candidates(dm_mount *m, nca_t *nca, key_cand *cands, int max,
                                  char *missing, size_t missingn, char *err, size_t errn) {
    static const char *area_names[3] = {"application", "ocean", "system"};
    int rights = 0;
    for (int i = 0; i < 16; i++) rights |= nca->rights_id[i];
    int n = 0;
    missing[0] = 0;
    if (rights) {
        ticket_t *tk = NULL;
        for (int i = 0; i < m->n_tickets; i++)
            if (!memcmp(m->tickets[i].rights_id, nca->rights_id, 16)) { tk = &m->tickets[i]; break; }
        if (!tk) return fail(err, errn, ENOENT,
                             "mount: the program NCA uses a title key and the dump carries no ticket for it");
        if (tk->size < 0x2B0) return fail(err, errn, EINVAL, "mount: the ticket in the dump is too short");
        if (tk->data[0x281] != 0) return fail(err, errn, EOPNOTSUPP,
                                              "mount: the ticket is personalized; only common tickets can be read");
        int suffixes[2], ns = generation_candidates(tk->data[0x285] + 1, suffixes);
        for (int i = 0; i < ns && n < max; i++) {
            char name[64]; snprintf(name, sizeof name, "titlekek_%02x", suffixes[i]);
            const uint8_t *kek = find_key(m, name, 16);
            if (!kek) { if (!missing[0]) snprintf(missing, missingn, "%s", name); continue; }
            aes_ctx c; aes_key(&c, kek);
            aes_decrypt(&c, tk->data + 0x180, cands[n].key);
            wipe(&c, sizeof c);
            n++;
        }
    } else {
        if (nca->key_area_index >= 3)
            return fail(err, errn, EINVAL, "mount: key area index %u in the program NCA", nca->key_area_index);
        int suffixes[2], ns = generation_candidates(nca->key_generation, suffixes);
        for (int i = 0; i < ns && n < max; i++) {
            char name[64]; snprintf(name, sizeof name, "key_area_key_%s_%02x", area_names[nca->key_area_index], suffixes[i]);
            const uint8_t *kek = find_key(m, name, 16);
            if (!kek) { if (!missing[0]) snprintf(missing, missingn, "%s", name); continue; }
            aes_ctx c; aes_key(&c, kek);
            uint8_t plain[0x40];
            for (int b = 0; b < 4; b++) aes_decrypt(&c, nca->enc_key_area + b * 16, plain + b * 16);
            wipe(&c, sizeof c);
            memcpy(cands[n].key, plain + 0x20, 16);   // slot 2: the AES-CTR key
            wipe(plain, sizeof plain);
            n++;
        }
    }
    if (!n) return fail(err, errn, ENOENT, "mount: prod.keys has no %s, which this game needs", missing);
    return n;
}
// Verify a section's hash tree head and locate its filesystem. The master
// hash covers the first hash level, so checking it at open proves the key
// and the section head without reading the whole section.
// Section-relative read for filesystem location: virtual for a BKTR RomFS
// section (the IVFC levels live in virtual space), physical otherwise.
static ssize_t sec_read_rel(dm_mount *m, layer_t *layer, int sec_idx, uint64_t off, void *buf, size_t n) {
    if (layer->bktr && sec_idx == layer->romfs_sec) return layer_read(m, layer, off, buf, n);
    return section_read(m, layer->nca, sec_idx, layer->nca->sec[sec_idx].start + off, buf, n);
}
static int section_fs_range(dm_mount *m, layer_t *layer, int sec_idx, char *err, size_t errn) {
    nca_t *nca = layer->nca;
    section_t *sec = &nca->sec[sec_idx];
    uint64_t sec_size = layer->bktr && sec_idx == layer->romfs_sec ? layer->virt_size
                                                                   : sec->end - sec->start;
    const uint8_t *hd = sec->fs_header + 8;   // hash_data
    if (sec->hash_type == 1) { sec->fs_off = 0; sec->fs_size = sec_size; return 0; }
    if (sec->hash_type == 3) {   // IVFC (RomFS)
        // Real layout (hactool/LibHac ivfc_hdr_t): num_levels counts the
        // master hash itself as level 0, so a real RomFS reports 7 and
        // carries 6 level headers at +0x10 (0x18 each: logical offset,
        // hash data size, block size log2, reserved); then 0x20 bytes of
        // salt/reserved at +0xA0 and the master hash at +0xC0. The reader
        // and the synthetic builder once shared an invented shape (levels
        // = header count, master hash at +0xA0 over the whole first
        // level), so every real RomFS -- Wonder's included -- was refused
        // as "IVFC with 7 levels" before its hash was even checked.
        if (memcmp(hd, "IVFC", 4)) return fail(err, errn, EINVAL, "mount: the RomFS section has no IVFC header (wrong key?)");
        uint32_t levels = rd32(hd + 0xC);
        if (levels < 3 || levels > 7) return fail(err, errn, EINVAL, "mount: IVFC with %u levels", levels);
        if (rd32(hd + 8) != 0x20)
            return fail(err, errn, EINVAL, "mount: IVFC master hash size %u", rd32(hd + 8));
        uint64_t first_off = 0, first_size = 0, last_off = 0, last_size = 0;
        uint32_t first_block_log = 0;
        int first_idx = -1, last_idx = -1;
        for (uint32_t i = 0; i + 1 < levels; i++) {   // level headers: levels - 1
            uint64_t off = rd64(hd + 0x10 + i * 0x18), size = rd64(hd + 0x18 + i * 0x18);
            if (!size) continue;
            if (off > sec_size || size > sec_size - off)
                return fail(err, errn, EINVAL, "mount: an IVFC level runs past its section");
            if (first_idx < 0) {
                first_off = off; first_size = size; first_idx = (int)i;
                first_block_log = rd32(hd + 0x20 + i * 0x18);
            }
            last_off = off; last_size = size; last_idx = (int)i;
        }
        if (last_idx < 0 || first_idx == last_idx)
            return fail(err, errn, EINVAL, "mount: IVFC without a hash and a data level");
        // The master hash covers the first hash level's first block
        // (zero-padded when the level is shorter, as LibHac validates the
        // superblock); by construction that level fits in one block, so a
        // larger one is a damaged or crafted header, not a real RomFS.
        if (first_block_log < 9 || first_block_log > 20)
            return fail(err, errn, EINVAL, "mount: IVFC hash block size 2^%u", first_block_log);
        uint64_t block = 1ull << first_block_log;
        if (first_size > block)
            return fail(err, errn, EINVAL, "mount: the first IVFC hash level is larger than its block");
        sha256_ctx sc; sha256_init(&sc);
        uint64_t at = first_off, left = first_size;
        while (left) {
            uint8_t buf[65536]; size_t take = left > sizeof buf ? sizeof buf : (size_t)left;
            if (sec_read_rel(m, layer, sec_idx, at, buf, take) < 0)
                return fail(err, errn, EIO, "mount: reading the RomFS hash level failed");
            sha256_update(&sc, buf, take); at += take; left -= take;
        }
        static const uint8_t zeros[65536] = {0};
        for (left = block - first_size; left;) {
            size_t take = left > sizeof zeros ? sizeof zeros : (size_t)left;
            sha256_update(&sc, zeros, take); left -= take;
        }
        uint8_t digest[32]; sha256_final(&sc, digest);
        if (memcmp(digest, hd + 0xC0, 32))
            return fail(err, errn, EINVAL, "mount: the RomFS section's master hash does not match (wrong key or a damaged dump)");
        sec->fs_off = last_off; sec->fs_size = last_size;
        return 0;
    }
    if (sec->hash_type == 2) {   // hierarchical SHA-256 (ExeFS partition FS)
        // Real layout (Switchbrew HierarchicalSha256Data): layer_count is 2,
        // region 0 is the hash table (one SHA-256 per block of the PFS0),
        // region 1 is the PFS0 itself, and the master hash at hd+0 covers
        // the hash table. The synthetic builder once invented a third
        // shape (hash-of-hashes, then hashes, then data after both), the
        // reader matched the invention, and every real ExeFS then failed
        // its PFS0 magic check -- reported as a master-hash mismatch
        // because the wrong-key candidate's error was the one kept.
        uint32_t layers = rd32(hd + 0x24);
        if (layers != 2) return fail(err, errn, EINVAL, "mount: ExeFS hash tree with %u layers", layers);
        uint64_t first_off = rd64(hd + 0x28), first_size = rd64(hd + 0x30);
        uint64_t last_off = rd64(hd + 0x38), last_size = rd64(hd + 0x40);
        if (first_off > sec_size || first_size > sec_size - first_off ||
            last_off > sec_size || last_size > sec_size - last_off)
            return fail(err, errn, EINVAL, "mount: an ExeFS hash layer runs past its section");
        sha256_ctx sc; sha256_init(&sc);
        uint64_t at = first_off, left = first_size;
        while (left) {
            uint8_t buf[65536]; size_t take = left > sizeof buf ? sizeof buf : (size_t)left;
            if (sec_read_rel(m, layer, sec_idx, at, buf, take) < 0)
                return fail(err, errn, EIO, "mount: reading the ExeFS hash layer failed");
            sha256_update(&sc, buf, take); at += take; left -= take;
        }
        uint8_t digest[32]; sha256_final(&sc, digest);
        if (memcmp(digest, hd, 32))
            return fail(err, errn, EINVAL, "mount: the ExeFS section's master hash does not match (wrong key or a damaged dump)");
        sec->fs_off = last_off;
        sec->fs_size = last_size;
        return 0;
    }
    return fail(err, errn, EOPNOTSUPP, "mount: section hash type %u is not read yet", sec->hash_type);
}

// ---- BKTR tables (Fase 6) ------------------------------------------------------
// An update's RomFS section is AesCtrEx (enc_type 4): patch data, then the
// indirect (relocation) bucket tree, then the AesCtrEx (subsection) bucket
// tree, all named by the FsHeader patch_info at +0x100. The tables are
// encrypted with the plain section CTR (upper IV from the FsHeader), like
// Horizon's meta storages. A bucket tree table is node storage (an L1 node
// of offsets, plus L2 nodes when there are very many entry sets) followed
// by entry sets; every node/set is 0x4000 with a 0x10 header
// (index, count, end offset). We need the entries in order, not the tree
// search, so the sets are read straight through and validated.
#define BKTR_NODE 0x4000
static uint64_t bktr_node_bytes(int entry_count, int entry_size) {
    int per_node = (BKTR_NODE - 0x10) / entry_size;
    int sets = (entry_count + per_node - 1) / per_node;
    int offsets_per_node = (BKTR_NODE - 0x10) / 8;
    int l2 = 0;
    if (sets > offsets_per_node) {
        int l2_count = (sets + offsets_per_node - 1) / offsets_per_node;
        l2 = (sets - (offsets_per_node - (l2_count - 1)) + offsets_per_node - 1) / offsets_per_node;
    }
    return (uint64_t)(1 + l2) * BKTR_NODE;
}
static int parse_bucket_table(dm_mount *m, layer_t *layer, int sec_idx,
                              uint64_t table_off, uint64_t table_size, const uint8_t header[16],
                              int entry_size, const char *what, char *err, size_t errn,
                              uint8_t **entries_out, int *n_out, uint64_t *end_out) {
    if (memcmp(header, "BKTR", 4) || rd32(header + 4) > 1)
        return fail(err, errn, EINVAL, "mount: the update's %s table has no BKTR header (wrong key or a damaged dump)", what);
    int entry_count = (int)rd32(header + 8);
    if (entry_count <= 0 || entry_count > 4000000)
        return fail(err, errn, EINVAL, "mount: implausible %s entry count %d in the update", what, entry_count);
    int per_node = (BKTR_NODE - 0x10) / entry_size;
    int sets = (entry_count + per_node - 1) / per_node;
    uint64_t node_bytes = bktr_node_bytes(entry_count, entry_size);
    if (table_size > (64ull << 20) || node_bytes + (uint64_t)sets * BKTR_NODE > table_size)
        return fail(err, errn, EINVAL, "mount: the update's %s table runs past its section", what);
    uint8_t *table = malloc((size_t)table_size);
    if (!table) return fail(err, errn, ENOMEM, "mount: out of memory for the %s table", what);
    section_t *sec = &layer->nca->sec[sec_idx];
    if (section_read(m, layer->nca, sec_idx, sec->start + table_off, table, (size_t)table_size) != (ssize_t)table_size) {
        free(table);
        return fail(err, errn, EIO, "mount: reading the update's %s table failed", what);
    }
    // L1 node: index 0, count of offsets, end offset of the whole tree.
    if (rd32(table) != 0 || rd32(table + 4) == 0 || rd32(table + 4) > (BKTR_NODE - 0x10) / 8) {
        free(table);
        return fail(err, errn, EINVAL, "mount: the update's %s table node is broken (wrong key?)", what);
    }
    *end_out = rd64(table + 8);
    uint8_t *entries = malloc((size_t)entry_count * entry_size);
    if (!entries) { free(table); return fail(err, errn, ENOMEM, "mount: out of memory"); }
    int done = 0;
    for (int set = 0; set < sets; set++) {
        const uint8_t *node = table + node_bytes + (uint64_t)set * BKTR_NODE;
        int count = (int)rd32(node + 4);
        if ((int)rd32(node) != set || count <= 0 || count > per_node || done + count > entry_count) {
            free(table); free(entries);
            return fail(err, errn, EINVAL, "mount: the update's %s entry set %d is broken (wrong key?)", what, set);
        }
        memcpy(entries + (size_t)done * entry_size, node + 0x10, (size_t)count * entry_size);
        done += count;
    }
    free(table);
    if (done != entry_count) {
        free(entries);
        return fail(err, errn, EINVAL, "mount: the update's %s table holds %d of %d entries", what, done, entry_count);
    }
    *entries_out = entries; *n_out = entry_count;
    return 0;
}
static void bktr_clear(layer_t *layer) {
    free(layer->reloc); layer->reloc = NULL; layer->n_reloc = 0;
    free(layer->subsec); layer->subsec = NULL; layer->n_subsec = 0;
    layer->bktr = 0; layer->virt_size = 0; layer->phys_data_size = 0;
}
// Parse and validate both BKTR tables of an update RomFS section. The
// section key candidate must already be in sec->key (the tables decrypt
// with it); a wrong candidate fails validation here or at the IVFC hash.
static int parse_bktr(dm_mount *m, layer_t *layer, int sec_idx, char *err, size_t errn) {
    section_t *sec = &layer->nca->sec[sec_idx];
    const uint8_t *patch = sec->fs_header + 0x100;
    uint64_t indirect_off = rd64(patch), indirect_size = rd64(patch + 8);
    uint64_t aes_off = rd64(patch + 0x20), aes_size = rd64(patch + 0x28);
    uint64_t sec_size = sec->end - sec->start;
    if (!indirect_size || !aes_size || indirect_off > aes_off ||
        indirect_size > aes_off - indirect_off ||
        aes_off > sec_size || aes_size > sec_size - aes_off || !indirect_off)
        return fail(err, errn, EINVAL,
                    "mount: the update's BKTR layout is broken (indirect %#llx+%#llx, aes-ctr-ex %#llx+%#llx, section %#llx)",
                    (unsigned long long)indirect_off, (unsigned long long)indirect_size,
                    (unsigned long long)aes_off, (unsigned long long)aes_size,
                    (unsigned long long)sec_size);
    uint8_t *raw = NULL; int n = 0; uint64_t virt_end = 0, phys_end = 0;
    if (parse_bucket_table(m, layer, sec_idx, indirect_off, indirect_size, patch + 0x10, 20,
                           "indirect", err, errn, &raw, &n, &virt_end))
        return -1;
    layer->reloc = calloc((size_t)n, sizeof *layer->reloc);
    if (!layer->reloc) { free(raw); return fail(err, errn, ENOMEM, "mount: out of memory"); }
    layer->n_reloc = n;
    layer->virt_size = virt_end;
    layer->phys_data_size = indirect_off;
    uint64_t base_size = 0;
    if (layer->base && layer->base->romfs_sec >= 0) {
        section_t *bs = &layer->base->nca->sec[layer->base->romfs_sec];
        base_size = bs->end - bs->start;
    }
    for (int i = 0; i < n; i++) {
        const uint8_t *e = raw + (size_t)i * 20;
        layer->reloc[i].virt = rd64(e);
        layer->reloc[i].phys = rd64(e + 8);
        layer->reloc[i].is_patch = rd32(e + 16);
        int bad = layer->reloc[i].is_patch > 1 ||
                  (i == 0 && layer->reloc[i].virt != 0) ||
                  (i > 0 && layer->reloc[i].virt <= layer->reloc[i - 1].virt) ||
                  layer->reloc[i].virt >= virt_end ||
                  (layer->reloc[i].is_patch && layer->reloc[i].phys >= indirect_off) ||
                  (!layer->reloc[i].is_patch && !layer->base) ||
                  (!layer->reloc[i].is_patch && layer->reloc[i].phys >= base_size);
        if (bad) {
            uint64_t virt = layer->reloc[i].virt, phys = layer->reloc[i].phys;
            uint32_t is_patch = layer->reloc[i].is_patch;
            int no_base = !layer->base;
            free(raw); bktr_clear(layer);
            return fail(err, errn, EINVAL,
                        "mount: the update's indirect entry %d is broken (virt %#llx phys %#llx patch %u)%s",
                        i, (unsigned long long)virt, (unsigned long long)phys, is_patch,
                        no_base ? " -- and no base game was given to read the original ranges from" : "");
        }
    }
    free(raw); raw = NULL;
    if (parse_bucket_table(m, layer, sec_idx, aes_off, aes_size, patch + 0x30, 16,
                           "aes-ctr-ex", err, errn, &raw, &n, &phys_end)) {
        bktr_clear(layer);
        return -1;
    }
    // The subsection tree's end offset is the physical patch-data size:
    // it ends where the indirect table begins, NOT where the aes-ctr-ex
    // table sits (the indirect table lies between them -- 0x8000 of it in
    // Wonder's merged XCI, tree end 0x6696a00, aes table 0x669ea00).
    // Comparing against aes_off was the synthetic fixture's invention.
    if (phys_end != indirect_off) {
        free(raw); bktr_clear(layer);
        return fail(err, errn, EINVAL, "mount: the update's aes-ctr-ex tree ends at %#llx, its patch data ends at %#llx",
                    (unsigned long long)phys_end, (unsigned long long)indirect_off);
    }
    layer->subsec = calloc((size_t)n, sizeof *layer->subsec);
    if (!layer->subsec) { free(raw); bktr_clear(layer); return fail(err, errn, ENOMEM, "mount: out of memory"); }
    layer->n_subsec = n;
    for (int i = 0; i < n; i++) {
        const uint8_t *e = raw + (size_t)i * 16;
        layer->subsec[i].off = rd64(e);
        layer->subsec[i].encrypted = e[8];
        layer->subsec[i].generation = rd32(e + 12);
        int bad = layer->subsec[i].encrypted > 1 ||
                  (i == 0 && layer->subsec[i].off != 0) ||
                  (i > 0 && layer->subsec[i].off <= layer->subsec[i - 1].off) ||
                  layer->subsec[i].off > indirect_off;
        if (bad) {
            uint64_t off = layer->subsec[i].off;
            free(raw); bktr_clear(layer);
            return fail(err, errn, EINVAL, "mount: the update's aes-ctr-ex entry %d is broken (off %#llx)",
                        i, (unsigned long long)off);
        }
    }
    free(raw);
    layer->bktr = 1;
    mlog("mount: BKTR update open: indirect %#llx aes-ctr-ex %#llx virt_end %#llx phys_end %#llx "
         "reloc %d subsec %d first(off %#llx enc %u gen %u) last(off %#llx enc %u gen %u)",
         (unsigned long long)indirect_off, (unsigned long long)aes_off,
         (unsigned long long)virt_end, (unsigned long long)phys_end,
         layer->n_reloc, layer->n_subsec,
         (unsigned long long)layer->subsec[0].off, layer->subsec[0].encrypted,
         layer->subsec[0].generation,
         (unsigned long long)layer->subsec[layer->n_subsec - 1].off,
         layer->subsec[layer->n_subsec - 1].encrypted,
         layer->subsec[layer->n_subsec - 1].generation);
    return 0;
}

// Open one section of the program NCA: checks, key resolution (the section's
// own hash/magic validates the candidate), filesystem location.
static int open_section(dm_mount *m, layer_t *layer, int sec_idx, const char *what, char *err, size_t errn) {
    nca_t *nca = layer->nca;
    section_t *sec = &nca->sec[sec_idx];
    if (sec->end <= sec->start || sec->end > nca->nca_size)
        return fail(err, errn, EINVAL, "mount: the %s section runs past its NCA", what);
    uint8_t digest[32];
    sha256(sec->fs_header, SECTOR, digest);
    if (memcmp(digest, nca->fs_hashes[sec_idx], 32))
        return fail(err, errn, EINVAL, "mount: the %s section header's SHA-256 does not match the NCA header (damaged dump)", what);
    if (rd64(sec->fs_header + 0x148) || rd64(sec->fs_header + 0x178))
        return fail(err, errn, EOPNOTSUPP, "mount: the %s section is sparse/compressed, which the mount does not read yet", what);
    if (sec->enc_type == 4 && sec->fs_type != 0)
        return fail(err, errn, EOPNOTSUPP,
                    "mount: the %s section is BKTR but not a RomFS; only an update's RomFS overlay is read", what);
    if (sec->enc_type != 1 && sec->enc_type != 3 && sec->enc_type != 4)
        return fail(err, errn, EOPNOTSUPP, "mount: the %s section's encryption type %u is not read yet", what, sec->enc_type);
    // The CTR upper IV is BE(secure_value) || BE(generation): the FsHeader
    // stores generation then secure_value (both LE at 0x140), and Horizon
    // writes the 64-bit upper IV (secure<<32 | generation) big-endian
    // (Atmosphere's AesCtrStorage::MakeIv; hactool reverses the stored
    // bytes, which is the same thing). Fases 3-5 had the two halves
    // swapped -- self-consistent in the synthetic tests, wrong against a
    // real dump; Fase 6 verification against those two references caught
    // it before the BKTR overlay built on it.
    uint32_t generation = rd32(sec->fs_header + 0x140), secure = rd32(sec->fs_header + 0x144);
    sec->generation = generation; sec->secure = secure;
    sec->nonce[0] = secure >> 24; sec->nonce[1] = secure >> 16; sec->nonce[2] = secure >> 8; sec->nonce[3] = secure;
    sec->nonce[4] = generation >> 24; sec->nonce[5] = generation >> 16; sec->nonce[6] = generation >> 8; sec->nonce[7] = generation;
    // Candidates: none needed for an unencrypted section or an NCZ (its
    // plaintext is what decompresses; the head keys ride in its table).
    key_cand cands[2]; int ncands = 1;
    memset(cands, 0, sizeof cands);
    if ((sec->enc_type == 3 || sec->enc_type == 4) && !nca->is_ncz) {
        char missing[64];
        ncands = section_key_candidates(m, nca, cands, 2, missing, sizeof missing, err, errn);
        if (ncands < 0) return -1;
    }
    char last_err[512] = "";
    int best_stage = -1;
    for (int i = 0; i < ncands; i++) {
        memcpy(sec->key, cands[i].key, 16);
        char cand_err[512] = "";
        int stage = 0;   // 1 once the section's own hash/magic checks passed
        // A BKTR section's tables parse (and validate) before its virtual
        // filesystem can be located; the IVFC master hash over the virtual
        // space then proves the whole overlay, base ranges included.
        int bktr_ok = sec->enc_type != 4 || parse_bktr(m, layer, sec_idx, cand_err, sizeof cand_err) == 0;
        if (bktr_ok && section_fs_range(m, layer, sec_idx, cand_err, sizeof cand_err) == 0) {
            stage = 1;
            // The filesystem's own magic is the last check (a hashless section
            // has no master hash to prove the key with).
            uint8_t magic[0x50];
            if (sec->fs_size >= sizeof magic && sec_read_rel(m, layer, sec_idx, sec->fs_off, magic, sizeof magic) == sizeof magic) {
                int ok = sec->fs_type == 0 ? rd64(magic) == 0x50 : !memcmp(magic, "PFS0", 4);
                if (ok) { sec->opened = 1; wipe(cands, sizeof cands); return 0; }
                snprintf(cand_err, sizeof cand_err, "mount: the %s filesystem does not start where its section says (wrong key?)", what);
            } else snprintf(cand_err, sizeof cand_err, "mount: the %s section is too small to hold a filesystem", what);
        }
        // Keep the error of the candidate that got furthest: the right key
        // failing the filesystem magic must not be masked by a wrong key's
        // hash mismatch (that masking hid the real ExeFS layout bug behind
        // "master hash does not match" on every real dump).
        if (stage > best_stage) {
            best_stage = stage;
            snprintf(last_err, sizeof last_err, "%s", cand_err);
        }
        if (sec->enc_type == 4) bktr_clear(layer);
        // A wrong candidate cached decrypted blocks under this section: drop
        // them before the next candidate (or a later retry) reads them back,
        // and cancel any queued prefetch so it cannot refill them under the
        // old key after the clear.
        pthread_mutex_lock(&m->pf_mu);
        m->pf_queued = 0;
        pthread_mutex_unlock(&m->pf_mu);
        pthread_mutex_lock(&m->cache_mu);
        for (int b = 0; b < 4096; b++) {
            cent_t **slot = &m->buckets[b];
            while (*slot) {
                cent_t *c = *slot;
                if ((c->key >> 40) == (uint64_t)nca->uid && ((c->key >> 32) & 0x7F) == (uint64_t)sec_idx) {
                    *slot = c->hnext;
                    if (c->lprev) c->lprev->lnext = c->lnext; else m->lru_head = c->lnext;
                    if (c->lnext) c->lnext->lprev = c->lprev; else m->lru_tail = c->lprev;
                    m->cache_bytes -= c->len;
                    free(c->data); free(c);
                } else slot = &c->hnext;
            }
        }
        pthread_mutex_unlock(&m->cache_mu);
    }
    wipe(cands, sizeof cands);
    return fail(err, errn, EINVAL, "%s", last_err[0] ? last_err : "mount: the section did not open");
}

// ---- RomFS index ------------------------------------------------------------------
// The directory/file tables stay in RAM as the RomFS stores them; entries are
// walked by their table offsets (parent/sibling/child chains), exactly the
// shape the real filesystem uses. No path strings are built for the whole
// tree: a lookup walks one component at a time.
#define ROMFS_NONE 0xFFFFFFFFu
typedef struct { uint32_t parent, sibling, child_dir, child_file, hash_next, name_size; } romfs_dir;
typedef struct { uint32_t parent, sibling; uint64_t off, size; uint32_t hash_next, name_size; } romfs_file;
static int romfs_dir_at(layer_t *layer, uint32_t at, romfs_dir *out, const char **name) {
    if (at == ROMFS_NONE || (uint64_t)at + 0x18 > layer->dir_table_size) return -1;
    const uint8_t *p = layer->dir_table + at;
    out->parent = rd32(p); out->sibling = rd32(p + 4); out->child_dir = rd32(p + 8);
    out->child_file = rd32(p + 12); out->hash_next = rd32(p + 16); out->name_size = rd32(p + 20);
    if ((uint64_t)at + 0x18 + out->name_size > layer->dir_table_size || out->name_size > 0x300) return -1;
    *name = (const char *)p + 0x18;
    return 0;
}
static int romfs_file_at(layer_t *layer, uint32_t at, romfs_file *out, const char **name) {
    if (at == ROMFS_NONE || (uint64_t)at + 0x20 > layer->file_table_size) return -1;
    const uint8_t *p = layer->file_table + at;
    out->parent = rd32(p); out->sibling = rd32(p + 4);
    out->off = rd64(p + 8); out->size = rd64(p + 16);
    out->hash_next = rd32(p + 24); out->name_size = rd32(p + 28);
    if ((uint64_t)at + 0x20 + out->name_size > layer->file_table_size || out->name_size > 0x300) return -1;
    if (out->off > layer->romfs_size || layer->romfs_data_off > layer->romfs_size - out->off ||
        out->size > layer->romfs_size - layer->romfs_data_off - out->off) return -1;
    *name = (const char *)p + 0x20;
    return 0;
}
static int parse_romfs(dm_mount *m, layer_t *layer, char *err, size_t errn) {
    section_t *sec = &layer->nca->sec[layer->romfs_sec];
    uint8_t header[0x50];
    if (sec_read_rel(m, layer, layer->romfs_sec, sec->fs_off, header, sizeof header) != sizeof header)
        return fail(err, errn, EIO, "mount: reading the RomFS header failed");
    if (rd64(header) != 0x50) return fail(err, errn, EINVAL, "mount: not a RomFS header in the program section");
    uint64_t dir_off = rd64(header + 24), dir_size = rd64(header + 32);
    uint64_t file_off = rd64(header + 56), file_size = rd64(header + 64);
    layer->romfs_data_off = rd64(header + 72);
    layer->romfs_size = sec->fs_size;
    if (dir_off > sec->fs_size || dir_size > sec->fs_size - dir_off ||
        file_off > sec->fs_size || file_size > sec->fs_size - file_off ||
        dir_size > MAX_TABLE_BYTES || file_size > MAX_TABLE_BYTES || layer->romfs_data_off > sec->fs_size)
        return fail(err, errn, EINVAL, "mount: RomFS tables run past their section");
    layer->dir_table = malloc(dir_size ? (size_t)dir_size : 1);
    layer->file_table = malloc(file_size ? (size_t)file_size : 1);
    if (!layer->dir_table || !layer->file_table) return fail(err, errn, ENOMEM, "mount: out of memory for the RomFS index");
    layer->dir_table_size = dir_size; layer->file_table_size = file_size;
    if (sec_read_rel(m, layer, layer->romfs_sec, sec->fs_off + dir_off, layer->dir_table, (size_t)dir_size) != (ssize_t)dir_size ||
        sec_read_rel(m, layer, layer->romfs_sec, sec->fs_off + file_off, layer->file_table, (size_t)file_size) != (ssize_t)file_size)
        return fail(err, errn, EIO, "mount: reading the RomFS tables failed");
    // Walk the whole tree once: counts for the log, and every chain, name and
    // file range proven in bounds before the game ever asks.
    uint32_t *stack = malloc(1024 * sizeof(uint32_t));
    if (!stack) return fail(err, errn, ENOMEM, "mount: out of memory");
    size_t sp = 0, cap = 1024;
    uint64_t steps = 0, step_cap = dir_size / 0x18 + file_size / 0x20 + 16;
    stack[sp++] = 0;   // the root is the first directory entry
    int bad = 0;
    while (sp && !bad) {
        uint32_t at = stack[--sp];
        romfs_dir d; const char *name;
        if (romfs_dir_at(layer, at, &d, &name)) { bad = 1; break; }
        layer->n_dirs++;
        for (uint32_t f = d.child_file; f != ROMFS_NONE;) {
            romfs_file fe; const char *fname;
            if (++steps > step_cap || romfs_file_at(layer, f, &fe, &fname)) { bad = 1; break; }
            layer->n_files++;
            f = fe.sibling;
        }
        for (uint32_t sub = d.child_dir; sub != ROMFS_NONE && !bad;) {
            romfs_dir sd; const char *sname;
            if (++steps > step_cap || romfs_dir_at(layer, sub, &sd, &sname)) { bad = 1; break; }
            if (sp == cap) {
                cap *= 2;
                uint32_t *p = realloc(stack, cap * sizeof(uint32_t));
                if (!p) { free(stack); return fail(err, errn, ENOMEM, "mount: out of memory"); }
                stack = p;
            }
            stack[sp++] = sub;
            sub = sd.sibling;
        }
    }
    free(stack);
    if (bad) return fail(err, errn, EINVAL, "mount: the RomFS directory/file tables are broken (damaged dump?)");
    return 0;
}
// Resolve a guest path to a directory entry offset, and optionally a file in
// it. Returns 0 with *dir_at set (and *file_at != ROMFS_NONE when the path
// names a file), -1 with errno.
static int romfs_lookup(layer_t *layer, const char *path, uint32_t *dir_at, uint32_t *file_at) {
    uint32_t dir = 0;
    *file_at = ROMFS_NONE;
    const char *p = path;
    while (*p) {
        while (*p == '/') p++;
        if (!*p) break;
        const char *end = strchr(p, '/');
        size_t len = end ? (size_t)(end - p) : strlen(p);
        int last = !end || !end[1] || (end[1] == '/' && !end[2]);
        if (len == 1 && p[0] == '.') { p = end ? end : p + len; continue; }
        if (len == 2 && p[0] == '.' && p[1] == '.') {
            romfs_dir d; const char *name;
            if (romfs_dir_at(layer, dir, &d, &name) || d.parent == ROMFS_NONE) { errno = ENOENT; return -1; }
            dir = d.parent;
            p = end ? end : p + len;
            continue;
        }
        romfs_dir d; const char *name;
        if (romfs_dir_at(layer, dir, &d, &name)) { errno = EIO; return -1; }
        uint32_t found_dir = ROMFS_NONE, found_file = ROMFS_NONE;
        for (uint32_t sub = d.child_dir; sub != ROMFS_NONE;) {
            romfs_dir sd; const char *sname;
            if (romfs_dir_at(layer, sub, &sd, &sname)) { errno = EIO; return -1; }
            if (sd.name_size == len && !memcmp(sname, p, len)) { found_dir = sub; break; }
            sub = sd.sibling;
        }
        if (found_dir == ROMFS_NONE && last) {
            for (uint32_t f = d.child_file; f != ROMFS_NONE;) {
                romfs_file fe; const char *fname;
                if (romfs_file_at(layer, f, &fe, &fname)) { errno = EIO; return -1; }
                if (fe.name_size == len && !memcmp(fname, p, len)) { found_file = f; break; }
                f = fe.sibling;
            }
        }
        if (found_dir != ROMFS_NONE) dir = found_dir;
        else if (found_file != ROMFS_NONE) { *dir_at = dir; *file_at = found_file; return 0; }
        else { errno = ENOENT; return -1; }
        p = end ? end : p + len;
    }
    *dir_at = dir;
    return 0;
}
static int layer_stat(dm_mount *m, layer_t *layer, const char *path,
                      dm_mount_entry *out, int log_fail) {
    if (!layer || layer->romfs_sec < 0) { errno = EINVAL; return -1; }
    uint32_t dir, file;
    if (romfs_lookup(layer, path, &dir, &file)) {
        if (log_fail) log_rom_failure(m, "stat", path, strerror(errno), 0, 0, -1, 0);
        return -1;
    }
    if (file != ROMFS_NONE) {
        romfs_file fe; const char *name;
        if (romfs_file_at(layer, file, &fe, &name)) {
            errno = EIO;
            if (log_fail) log_rom_failure(m, "stat", path, "broken RomFS file entry", 0, 0, -1, 0);
            return -1;
        }
        out->is_dir = 0; out->size = fe.size;
    } else { out->is_dir = 1; out->size = 0; }
    return 0;
}
static int layer_list(dm_mount *m, layer_t *layer, const char *dir_path,
                      int (*cb)(void *, const char *, int, uint64_t), void *ctx,
                      int log_fail) {
    if (!layer || layer->romfs_sec < 0) { errno = EINVAL; return -1; }
    uint32_t dir, file;
    if (romfs_lookup(layer, dir_path, &dir, &file)) {
        if (log_fail) log_rom_failure(m, "list", dir_path, strerror(errno), 0, 0, -1, 0);
        return -1;
    }
    if (file != ROMFS_NONE) {
        errno = ENOTDIR;
        if (log_fail) log_rom_failure(m, "list", dir_path, strerror(errno), 0, 0, -1, 0);
        return -1;
    }
    romfs_dir d; const char *name;
    if (romfs_dir_at(layer, dir, &d, &name)) { errno = EIO; return -1; }
    char buf[0x301];
    for (uint32_t sub = d.child_dir; sub != ROMFS_NONE;) {
        romfs_dir sd; const char *sname;
        if (romfs_dir_at(layer, sub, &sd, &sname)) { errno = EIO; return -1; }
        memcpy(buf, sname, sd.name_size); buf[sd.name_size] = 0;
        if (cb(ctx, buf, 1, 0)) return 0;
        sub = sd.sibling;
    }
    for (uint32_t f = d.child_file; f != ROMFS_NONE;) {
        romfs_file fe; const char *fname;
        if (romfs_file_at(layer, f, &fe, &fname)) { errno = EIO; return -1; }
        memcpy(buf, fname, fe.name_size); buf[fe.name_size] = 0;
        if (cb(ctx, buf, 0, fe.size)) return 0;
        f = fe.sibling;
    }
    return 0;
}
static dm_mount_file *layer_open_file(dm_mount *m, layer_t *layer, const char *path,
                                      uint64_t *size_out, int log_fail) {
    if (!m || !layer || layer->romfs_sec < 0) { errno = EINVAL; return NULL; }
    uint32_t dir, file;
    if (romfs_lookup(layer, path, &dir, &file)) {
        if (log_fail) log_rom_failure(m, "open", path, strerror(errno), 0, 0, -1, 0);
        return NULL;
    }
    if (file == ROMFS_NONE) {
        errno = EISDIR;
        if (log_fail) log_rom_failure(m, "open", path, "is a directory", 0, 0, -1, 0);
        return NULL;
    }
    romfs_file fe; const char *name;
    if (romfs_file_at(layer, file, &fe, &name)) {
        errno = EIO;
        if (log_fail) log_rom_failure(m, "open", path, "broken RomFS file entry", 0, 0, -1, 0);
        return NULL;
    }
    dm_mount_file *f = calloc(1, sizeof *f);
    if (!f) { errno = ENOMEM; return NULL; }
    f->path = strdup(path ? path : "?");
    if (!f->path) { free(f); errno = ENOMEM; return NULL; }
    section_t *sec = &layer->nca->sec[layer->romfs_sec];
    f->m = m;
    f->layer = layer;
    f->off = sec->fs_off + layer->romfs_data_off + fe.off;
    f->size = fe.size;
    if (size_out) *size_out = fe.size;
    return f;
}
ssize_t dm_mount_file_pread(dm_mount_file *f, uint64_t off, void *buf, size_t n) {
    if (!f) { errno = EINVAL; return -1; }
    if (off >= f->size) return 0;
    if (n > f->size - off) n = (size_t)(f->size - off);
    ssize_t r = layer_read(f->m, f->layer, f->off + off, buf, n);
    if (r < 0) {
        int e = errno;
        log_rom_failure(f->m, "read", f->path, strerror(e), off, n, -1, f->size);
        errno = e;
    } else if ((uint64_t)r < n && off + (uint64_t)r < f->size) {
        // Short before end of file: the reader gave up mid-file. (Short at
        // EOF is the guest probing past the end; hle_fs logs that case
        // with the guest path when the game demanded a full read.)
        log_rom_failure(f->m, "read", f->path, "short read before end of file",
                        off, n, r, f->size);
    }
    return r;
}
void dm_mount_file_close(dm_mount_file *f) { if (f) free(f->path); free(f); }
ssize_t dm_mount_pread(dm_mount *m, const char *path, uint64_t off, void *buf, size_t n) {
    dm_mount_file *f = dm_mount_open_file(m, path, NULL);
    if (!f) return -1;
    ssize_t r = dm_mount_file_pread(f, off, buf, n);
    int e = errno;
    dm_mount_file_close(f);
    errno = e;
    return r;
}


int dm_mount_stat(dm_mount *m, const char *path, dm_mount_entry *out) {
    return layer_stat(m, m ? m->rom_layer : NULL, path, out, 1);
}
int dm_mount_stat_probe(dm_mount *m, const char *path, dm_mount_entry *out) {
    // Existence probe (the provider's write-errno check): a miss here is
    // not a failed rom read and must not spend the failure log's budget.
    return layer_stat(m, m ? m->rom_layer : NULL, path, out, 0);
}
int dm_mount_list(dm_mount *m, const char *dir,
                  int (*cb)(void *, const char *, int, uint64_t), void *ctx) {
    return layer_list(m, m ? m->rom_layer : NULL, dir, cb, ctx, 1);
}
dm_mount_file *dm_mount_open_file(dm_mount *m, const char *path, uint64_t *size_out) {
    return layer_open_file(m, m ? m->rom_layer : NULL, path, size_out, 1);
}
static layer_t *aoc_layer(dm_mount *m, int index) {
    if (!m) return NULL;
    for (int i = 0; i < m->n_aoc; i++) if (m->aoc[i].index == index) return m->aoc[i].layer;
    return NULL;
}
int dm_mount_aoc_indices(const dm_mount *m, int *out, int max) {
    if (!m) return 0;
    for (int i = 0; i < m->n_aoc && i < max; i++) out[i] = m->aoc[i].index;
    return m->n_aoc;
}
int dm_mount_aoc_stat(dm_mount *m, int index, const char *path, dm_mount_entry *out) {
    layer_t *layer = aoc_layer(m, index);
    if (!layer) { errno = ENOENT; return -1; }
    return layer_stat(m, layer, path, out, 1);
}
int dm_mount_aoc_stat_probe(dm_mount *m, int index, const char *path, dm_mount_entry *out) {
    layer_t *layer = aoc_layer(m, index);
    if (!layer) { errno = ENOENT; return -1; }
    return layer_stat(m, layer, path, out, 0);
}
int dm_mount_aoc_list(dm_mount *m, int index, const char *dir,
                      int (*cb)(void *, const char *, int, uint64_t), void *ctx) {
    layer_t *layer = aoc_layer(m, index);
    if (!layer) { errno = ENOENT; return -1; }
    return layer_list(m, layer, dir, cb, ctx, 1);
}
dm_mount_file *dm_mount_aoc_open_file(dm_mount *m, int index, const char *path, uint64_t *size_out) {
    layer_t *layer = aoc_layer(m, index);
    if (!layer) { errno = ENOENT; return NULL; }
    return layer_open_file(m, layer, path, size_out, 1);
}

// ---- ExeFS index -------------------------------------------------------------------
static int parse_exefs(dm_mount *m, layer_t *layer, char *err, size_t errn) {
    nca_t *nca = layer->nca;
    section_t *sec = &nca->sec[layer->exefs_sec];
    uint64_t base = sec->start + sec->fs_off;
    uint8_t head[16];
    if (sec->fs_size < sizeof head || section_read(m, nca, layer->exefs_sec, base, head, sizeof head) != sizeof head ||
        memcmp(head, "PFS0", 4))
        return fail(err, errn, EINVAL, "mount: the ExeFS does not start with a PFS0 table");
    uint32_t n = rd32(head + 4), st = rd32(head + 8);
    if (n > 1024 || 16 + (uint64_t)n * 0x18 + st > sec->fs_size)
        return fail(err, errn, EINVAL, "mount: implausible ExeFS table (%u modules)", n);
    uint8_t *table = malloc((size_t)n * 0x18 + st + 1);
    if (!table) return fail(err, errn, ENOMEM, "mount: out of memory");
    if (section_read(m, nca, layer->exefs_sec, base + 16, table, (size_t)n * 0x18 + st) != (ssize_t)((size_t)n * 0x18 + st)) {
        free(table); return fail(err, errn, EIO, "mount: reading the ExeFS table failed");
    }
    layer->exefs = calloc(n ? n : 1, sizeof *layer->exefs);
    if (!layer->exefs) { free(table); return fail(err, errn, ENOMEM, "mount: out of memory"); }
    uint64_t data = base + 16 + (uint64_t)n * 0x18 + st;
    for (uint32_t i = 0; i < n; i++) {
        const uint8_t *e = table + (size_t)i * 0x18;
        uint64_t off = rd64(e), size = rd64(e + 8);
        uint32_t name_off = rd32(e + 16);
        if (name_off > st) { free(table); return fail(err, errn, EINVAL, "mount: ExeFS name past its string table"); }
        const char *name = st ? (const char *)table + (size_t)n * 0x18 + name_off : "";
        size_t maxlen = st ? st - name_off : 0, len = 0;
        while (len < maxlen && name[len]) len++;
        if (len >= sizeof layer->exefs[0].name) len = sizeof layer->exefs[0].name - 1;
        memcpy(layer->exefs[i].name, name, len); layer->exefs[i].name[len] = 0;
        if (off > sec->fs_size || size > sec->fs_size - off ||
            data - base > sec->fs_size - off - size) { free(table); return fail(err, errn, EINVAL, "mount: ExeFS module %s runs past its section", layer->exefs[i].name); }
        layer->exefs[i].off = data + off;
        layer->exefs[i].size = size;
        layer->n_exefs++;
    }
    free(table);
    return 0;
}
int dm_mount_exefs_list(dm_mount *m, int (*cb)(void *, const char *, int, uint64_t), void *ctx) {
    layer_t *layer = m ? m->exefs_layer : NULL;
    if (!layer || layer->exefs_sec < 0) { errno = EINVAL; return -1; }
    for (int i = 0; i < layer->n_exefs; i++)
        if (cb(ctx, layer->exefs[i].name, 0, layer->exefs[i].size)) return 0;
    return 0;
}
ssize_t dm_mount_exefs_pread(dm_mount *m, const char *name, uint64_t off, void *buf, size_t n,
                             uint64_t *size_out) {
    layer_t *layer = m ? m->exefs_layer : NULL;
    if (!layer || layer->exefs_sec < 0) { errno = EINVAL; return -1; }
    for (int i = 0; i < layer->n_exefs; i++) {
        if (strcmp(layer->exefs[i].name, name)) continue;
        if (size_out) *size_out = layer->exefs[i].size;
        if (off >= layer->exefs[i].size) return 0;
        if (n > layer->exefs[i].size - off) n = (size_t)(layer->exefs[i].size - off);
        return section_read(m, layer->nca, layer->exefs_sec, layer->exefs[i].off + off, buf, n);
    }
    errno = ENOENT;
    return -1;
}

// ---- open / close ---------------------------------------------------------------------
uint64_t dm_mount_title_id(const dm_mount *m) { return m && m->program ? m->program->title_id : 0; }
int dm_mount_has_romfs(const dm_mount *m) { return m && m->rom_layer && m->rom_layer->romfs_sec >= 0; }
int dm_mount_has_update(const dm_mount *m) { return m && m->has_update; }
// The hash table size of the RomFS builder, as hle_fs.c sizes the same cache
// for a folder RomFS: 3 below 3 entries, odd below 19, else the next number
// with no prime factor up to 17.
static uint64_t romfs_buckets(uint64_t n) {
    if (n < 3) return 3;
    if (n < 19) return n | 1;
    while (!(n % 2 && n % 3 && n % 5 && n % 7 && n % 11 && n % 13 && n % 17)) n++;
    return n;
}
static uint64_t layer_work_size(const layer_t *layer) {
    if (!layer || layer->romfs_sec < 0) return 0;
    // The tables as parsed are the entries and names the real cache holds.
    return 4 * romfs_buckets(layer->n_dirs) + layer->dir_table_size +
           4 * romfs_buckets(layer->n_files) + layer->file_table_size;
}
uint64_t dm_mount_romfs_work_size(const dm_mount *m) {
    return m ? layer_work_size(m->rom_layer) : 0;
}
uint64_t dm_mount_aoc_work_size(const dm_mount *m, int index) {
    if (!m) return 0;
    for (int i = 0; i < m->n_aoc; i++)
        if (m->aoc[i].index == index) return layer_work_size(m->aoc[i].layer);
    return 0;
}
void dm_mount_info(const dm_mount *m, char *buf, size_t n) {
    if (!m || !m->program) { snprintf(buf, n, "mount: not open"); return; }
    int control = 0, meta = 0, other = 0;
    for (int i = 0; i < m->n_ncas; i++) {
        if (m->ncas[i].content_type == 2) control++;
        else if (m->ncas[i].content_type == 1) meta++;
        else if (&m->ncas[i] != m->program &&
                 !(m->update_layer && &m->ncas[i] == m->update_layer->nca) &&
                 m->ncas[i].content_type != 4) other++;
    }
    layer_t *rom = m->rom_layer, *exe = m->exefs_layer;
    char aoc[128] = "";
    for (int i = 0; i < m->n_aoc; i++)
        snprintf(aoc + strlen(aoc), sizeof aoc - strlen(aoc), "%s%d", i ? "," : "", m->aoc[i].index);
    snprintf(buf, n,
             "mount: title %016llX from %s%s, RomFS %llu files in %llu dirs%s, ExeFS %d modules%s, "
             "block cache %llu MB (hits %llu, misses %llu, prefetched %llu); DLC mounted {%s}, %d control, %d meta, %d other NCA(s) catalogued; selection: %s",
             (unsigned long long)m->program->title_id, m->dumps[m->program->dump].path,
             m->has_update ? " + update" : "",
             (unsigned long long)(rom ? rom->n_files : 0), (unsigned long long)(rom ? rom->n_dirs : 0),
             rom && rom->bktr ? " (BKTR overlay: update ranges over the base)" : "",
             exe ? exe->n_exefs : 0,
             exe && m->update_layer && exe == m->update_layer ? " (update)" : "",
             (unsigned long long)(m->cache_cap >> 20),
             (unsigned long long)m->cache_hits, (unsigned long long)m->cache_misses,
             (unsigned long long)m->cache_prefetched,
             aoc, control, meta, other,
             m->selection[0] ? m->selection : "not recorded");
}
static void layer_free(layer_t *layer) {
    if (!layer) return;
    free(layer->dir_table); free(layer->file_table); free(layer->exefs);
    bktr_clear(layer);
    free(layer);
}
void dm_mount_close(dm_mount *m) {
    if (!m) return;
    if (m->rom_failures > 1)
        mlog("mount: rom failure summary at close: %lu failures, first: %s",
             m->rom_failures, m->first_fail);
    if (m->pf_started) {
        pthread_mutex_lock(&m->pf_mu); m->pf_stop = 1; pthread_cond_signal(&m->pf_cv); pthread_mutex_unlock(&m->pf_mu);
        pthread_join(m->pf_thread, NULL); m->pf_started = 0;
    }
    for (int b = 0; b < 4096; b++) {
        cent_t *c = m->buckets[b];
        while (c) { cent_t *next = c->hnext; free(c->data); free(c); c = next; }
    }
    pthread_mutex_destroy(&m->cache_mu);
    pthread_mutex_destroy(&m->fail_mu);
    pthread_mutex_destroy(&m->pf_mu);
    pthread_cond_destroy(&m->pf_cv);
    layer_free(m->base_layer);
    layer_free(m->update_layer);
    for (int i = 0; i < m->n_aoc; i++) layer_free(m->aoc[i].layer);
    free(m->aoc);
    for (int i = 0; i < m->n_ncas; i++) {
        free(m->ncas[i].entry_name);
        free(m->ncas[i].ncz_comp_off);
        if (m->ncas[i].ncz_secs) { wipe(m->ncas[i].ncz_secs, (size_t)m->ncas[i].n_ncz_secs * sizeof *m->ncas[i].ncz_secs); free(m->ncas[i].ncz_secs); }
        for (int s = 0; s < 4; s++) wipe(m->ncas[i].sec[s].key, 16);
    }
    free(m->ncas);
    for (int i = 0; i < m->n_tickets; i++) { wipe(m->tickets[i].data, m->tickets[i].size); free(m->tickets[i].data); }
    free(m->tickets);
    if (m->keys) { wipe(m->keys, (size_t)m->n_keys * sizeof *m->keys); free(m->keys); }
    for (int i = 0; i < m->n_dumps; i++) {
        if (m->dumps[i].fd >= 0) close(m->dumps[i].fd);
        for (int e = 0; e < m->dumps[i].n_entries; e++) free(m->dumps[i].entries[e].name);
        free(m->dumps[i].entries);
        free(m->dumps[i].path);
    }
    free(m->dumps);
    free(m);
}
static layer_t *layer_new(nca_t *nca) {
    layer_t *layer = calloc(1, sizeof *layer);
    if (!layer) return NULL;
    layer->nca = nca;
    layer->romfs_sec = layer->exefs_sec = -1;
    for (int i = 0; i < 4; i++) {
        section_t *sec = &nca->sec[i];
        if (sec->end <= sec->start) continue;
        if (sec->fs_type == 0 && layer->romfs_sec < 0) layer->romfs_sec = i;
        if (sec->fs_type == 1 && layer->exefs_sec < 0) layer->exefs_sec = i;
    }
    return layer;
}
static int layer_open(dm_mount *m, layer_t *layer, const char *name, char *err, size_t errn) {
    char what[64];
    if (layer->exefs_sec >= 0) {
        snprintf(what, sizeof what, "%s ExeFS", name);
        if (open_section(m, layer, layer->exefs_sec, what, err, errn) || parse_exefs(m, layer, err, errn))
            return -1;
    }
    if (layer->romfs_sec >= 0) {
        snprintf(what, sizeof what, "%s RomFS", name);
        if (open_section(m, layer, layer->romfs_sec, what, err, errn) || parse_romfs(m, layer, err, errn))
            return -1;
    }
    return 0;
}

// ---- base/update selection (CNMT first, section shape as fallback) -------------
// A real update's program NCA carries the base title ID, so the header
// title alone cannot tell base from update (nx_extract Program.cs says
// exactly this and selects merged dumps from the content metas). The
// CNMT inside each meta NCA (content_type 1) names its title, type
// (0x80 Application, 0x81 Patch, 0x82 AddOnContent), version and content
// entries (0x38 bytes: hash, content ID, size, type, id offset); the
// content ID is the entry file name. When no usable CNMT names the
// program NCAs, the section shape decides: BKTR/AesCtrEx RomFS
// (enc_type 4) is the patch (LibHac IsPatchSection), the non-patch
// program of the same title is the base, GameCard-vs-Download
// distribution and dump order break ties (a plain full-RomFS update).
static const char *content_type_name(unsigned t) {
    switch (t) {
        case 0: return "program"; case 1: return "meta";
        case 2: return "control"; case 3: return "manual";
        case 4: return "data"; case 5: return "public-data";
        default: return "unknown";
    }
}
static int nca_has_bktr_romfs(const nca_t *nca) {
    for (int i = 0; i < 4; i++)
        if (nca->sec[i].end > nca->sec[i].start &&
            nca->sec[i].fs_type == 0 && nca->sec[i].enc_type == 4) return 1;
    return 0;
}
static int nca_is_patch_program(const nca_t *nca) {
    return nca->content_type == 0 &&
           (nca_has_bktr_romfs(nca) || (nca->title_id & 0xFFF) == 0x800);
}
typedef struct {
    uint64_t title_id;
    uint32_t version;
    uint8_t type;               // 0x80 application, 0x81 patch, 0x82 add-on
    nca_t *meta;                // the meta NCA it was read from
    nca_t *program;             // program entry matched by content ID, or NULL
    int program_listed;         // a program entry exists but matched no NCA
} cnmt_t;
static int entry_id_matches(const nca_t *nca, const uint8_t id[16]) {
    if (!nca->entry_name) return 0;
    char hex[33];
    for (int i = 0; i < 16; i++) snprintf(hex + i * 2, 3, "%02x", id[i]);
    size_t n = strlen(nca->entry_name);
    if (n < 32) return 0;
    for (int i = 0; i < 32; i++) {
        char c = nca->entry_name[i];
        if (c >= 'A' && c <= 'Z') c += 32;
        if (c != hex[i]) return 0;
    }
    return nca->entry_name[32] == '.' || nca->entry_name[32] == 0;
}
typedef struct { dm_mount *m; layer_t *layer; char prefix[1024]; char found[1024]; int depth; } cnmt_find;
static int cnmt_find_cb(void *vctx, const char *name, int is_dir, uint64_t size);
static int cnmt_find_cb(void *vctx, const char *name, int is_dir, uint64_t size) {
    (void)size;
    cnmt_find *ctx = vctx;
    char path[1024];
    if (snprintf(path, sizeof path, "%s/%s", ctx->prefix, name) >= (int)sizeof path) return 0;
    if (is_dir) {
        if (ctx->depth >= 4 || ctx->found[0]) return 0;
        cnmt_find sub = *ctx;
        snprintf(sub.prefix, sizeof sub.prefix, "%s", path);
        sub.depth++;
        layer_list(ctx->m, ctx->layer, path, cnmt_find_cb, &sub, 0);
        if (sub.found[0]) snprintf(ctx->found, sizeof ctx->found, "%s", sub.found);
        return ctx->found[0] != 0;
    }
    if (ends_with_ci(name, ".cnmt")) {
        snprintf(ctx->found, sizeof ctx->found, "%s", path);
        return 1;
    }
    return 0;
}
// Read every meta NCA's CNMT. A meta that cannot be read is logged and
// skipped (the section-shape fallback still selects); it never fails
// the mount by itself, and hash verification is the section opener's,
// unchanged.
static cnmt_t *read_cnmts(dm_mount *m, int *n_out) {
    cnmt_t *list = NULL;
    int n = 0, cap = 0;
    for (int i = 0; i < m->n_ncas; i++) {
        nca_t *meta = &m->ncas[i];
        if (meta->content_type != 1) continue;
        layer_t *layer = layer_new(meta);
        char err[512] = "";
        if (!layer || layer->romfs_sec < 0 ||
            layer_open(m, layer, "meta", err, sizeof err)) {
            mlog("mount: catalogue: meta NCA %s (title %016llX) has no readable CNMT section: %s",
                 meta->entry_name ? meta->entry_name : "?", (unsigned long long)meta->title_id,
                 err[0] ? err : "no RomFS section");
            layer_free(layer);
            continue;
        }
        cnmt_find ctx = {m, layer, "", "", 0};
        layer_list(m, layer, "/", cnmt_find_cb, &ctx, 0);
        uint64_t size = 0;
        dm_mount_file *f = ctx.found[0] ? layer_open_file(m, layer, ctx.found, &size, 0) : NULL;
        uint8_t *data = NULL;
        if (f && size >= 0x20 && size <= (16ull << 20)) {
            data = malloc((size_t)size);
            if (data && dm_mount_file_pread(f, 0, data, (size_t)size) != (ssize_t)size) {
                free(data); data = NULL;
            }
        }
        if (f) dm_mount_file_close(f);
        if (!data) {
            mlog("mount: catalogue: meta NCA %s (title %016llX) holds no readable .cnmt file",
                 meta->entry_name ? meta->entry_name : "?", (unsigned long long)meta->title_id);
            layer_free(layer);
            continue;
        }
        cnmt_t c;
        memset(&c, 0, sizeof c);
        c.title_id = rd64(data);
        c.version = rd32(data + 8);
        c.type = data[0xC];
        c.meta = meta;
        unsigned ext = data[0xE] | data[0xF] << 8;
        unsigned count = data[0x10] | data[0x11] << 8;
        uint64_t entries = 0x20ull + ext;
        int best_offset = 256;
        if (entries + (uint64_t)count * 0x38 <= size) {
            for (unsigned e = 0; e < count; e++) {
                const uint8_t *rec = data + entries + (uint64_t)e * 0x38;
                if (rec[0x36] != 1) continue;   // NcmContentType Program
                c.program_listed = 1;
                int id_offset = rec[0x37];
                for (int j = 0; j < m->n_ncas; j++) {
                    nca_t *cand = &m->ncas[j];
                    if (cand->content_type != 0 || !entry_id_matches(cand, rec + 0x20)) continue;
                    // Program 0 wins in a multi-program title (lowest id
                    // offset, then lowest title ID, as nx_extract picks).
                    if (!c.program || id_offset < best_offset ||
                        (id_offset == best_offset && cand->title_id < c.program->title_id)) {
                        c.program = cand;
                        best_offset = id_offset;
                    }
                }
            }
        } else {
            mlog("mount: catalogue: CNMT %016llX in %s is truncated (%u entries past its %llu bytes); ignored for selection",
                 (unsigned long long)c.title_id, meta->entry_name ? meta->entry_name : "?",
                 count, (unsigned long long)size);
            free(data);
            layer_free(layer);
            continue;
        }
        free(data);
        layer_free(layer);
        mlog("mount: content meta %016llX type %s (0x%02X) version %u, program %s",
             (unsigned long long)c.title_id,
             c.type == 0x80 ? "Application" : c.type == 0x81 ? "Patch" :
             c.type == 0x82 ? "AddOnContent" : "other", c.type, c.version,
             c.program ? (c.program->entry_name ? c.program->entry_name : "?") :
             c.program_listed ? "listed but not in the catalogue" : "none listed");
        if (n == cap) {
            cap = cap ? cap * 2 : 8;
            cnmt_t *grown = realloc(list, (size_t)cap * sizeof *grown);
            if (!grown) { free(list); *n_out = 0; return NULL; }
            list = grown;
        }
        list[n++] = c;
    }
    *n_out = n;
    return list;
}
// Choose base and update; fills m->selection and each program NCA's
// role/reason. Returns 0 with *base set, or -1 when there is no base
// (*update then names a patch-only dump, for the honest refusal).
static int select_base_update(dm_mount *m, const cnmt_t *cnmts, int n_cnmts,
                              nca_t **base_out, nca_t **update_out) {
    const cnmt_t *app = NULL, *patch = NULL;
    for (int i = 0; i < n_cnmts; i++) {
        const cnmt_t *c = &cnmts[i];
        if (c->type != 0x80 || !c->program) continue;
        if (!app || c->title_id < app->title_id ||
            (c->title_id == app->title_id && c->version > app->version)) app = c;
    }
    nca_t *base = app ? app->program : NULL;
    const char *base_how = app ? "CNMT" : NULL;
    if (!base) {
        // Non-patch program; a GameCard base beats a Download plain
        // update in a merged card whatever their order, else the
        // lowest title (program 0), else first given (separate dumps
        // are given base first).
        int any_card = 0;
        for (int i = 0; i < m->n_ncas; i++)
            if (m->ncas[i].content_type == 0 && !nca_is_patch_program(&m->ncas[i]) &&
                m->ncas[i].distribution == 1) any_card = 1;
        for (int i = 0; i < m->n_ncas; i++) {
            nca_t *cand = &m->ncas[i];
            if (cand->content_type != 0 || nca_is_patch_program(cand)) continue;
            if (any_card && cand->distribution != 1) continue;
            if (!base || cand->title_id < base->title_id) base = cand;
        }
        if (base) base_how = any_card ? "GameCard program" : "non-patch program";
    }
    nca_t *update = NULL;
    const char *update_how = NULL;
    uint32_t patch_version = 0;
    const cnmt_t *patch_missing = NULL;
    if (base) {
        uint64_t app_title = app ? app->title_id : base->title_id;
        for (int i = 0; i < n_cnmts; i++) {
            const cnmt_t *c = &cnmts[i];
            if (c->type != 0x81 || c->title_id != (app_title | 0x800)) continue;
            if (c->program) { if (!patch || c->version > patch->version) patch = c; }
            else if (c->program_listed &&
                     (!patch_missing || c->version > patch_missing->version))
                patch_missing = c;
        }
        if (patch && patch->program != base) {
            update = patch->program;
            update_how = "CNMT";
            patch_version = patch->version;
        }
    }
    if (base && !update) {
        // Section-shape fallback: a patch program of this title (BKTR
        // RomFS, or the legacy ...800 header), else a plain program of
        // the same title beside the base (full-RomFS update). Last
        // given wins among equals (the newest update dump is last).
        nca_t *plain = NULL;
        for (int i = 0; i < m->n_ncas; i++) {
            nca_t *cand = &m->ncas[i];
            if (cand->content_type != 0 || cand == base) continue;
            if (cand->title_id != base->title_id &&
                cand->title_id != (base->title_id | 0x800)) continue;
            if (nca_is_patch_program(cand)) update = cand;
            else if (cand->title_id == base->title_id) plain = cand;
        }
        if (update) update_how = nca_has_bktr_romfs(update) ? "BKTR section" : "patch title";
        else if (plain) { update = plain; update_how = "plain program beside the base"; }
    }
    if (base && patch_missing &&
        (!patch || patch_missing->version > patch->version) &&
        (!update || (update_how && !strcmp(update_how, "CNMT")))) {
        // The dump claims an update whose program NCA is not in it:
        // serving the base RomFS under update modules is the Wonder
        // crash, so refuse and let the provider fall back to the
        // extracted folder. (Renamed entries still select by BKTR
        // above; this is only when no update program exists at all.)
        snprintf(m->selection, sizeof m->selection,
                 "patch CNMT v%u lists a program NCA that is not in the dump",
                 patch_missing->version);
        *base_out = base;
        *update_out = NULL;
        return -2;
    }
    if (!base) {
        for (int i = 0; i < m->n_ncas && !update; i++)
            if (nca_is_patch_program(&m->ncas[i])) update = &m->ncas[i];
        *base_out = NULL;
        *update_out = update;
        return -1;
    }
    if (update && patch)
        snprintf(m->selection, sizeof m->selection,
                 "base by %s, update by %s patch v%u", base_how, update_how,
                 patch_version);
    else if (update)
        snprintf(m->selection, sizeof m->selection,
                 "base by %s, update by %s", base_how, update_how);
    else
        snprintf(m->selection, sizeof m->selection,
                 "base by %s, no update program for this title", base_how);
    if (!patch && update)
        snprintf(m->selection + strlen(m->selection),
                 sizeof m->selection - strlen(m->selection), " (no usable patch CNMT)");
    // Roles and the reason every other program NCA was not chosen.
    for (int i = 0; i < m->n_ncas; i++) {
        nca_t *nca = &m->ncas[i];
        if (nca == base) { nca->role = "base"; continue; }
        if (nca == update) { nca->role = "update"; continue; }
        switch (nca->content_type) {
            case 1: nca->role = "meta"; break;
            case 2: nca->role = "control";
                    snprintf(nca->reason, sizeof nca->reason, "catalogued only");
                    break;
            case 4: case 5: nca->role = "data"; break;   // DLC loop refines
            case 0: {
                nca->role = "other";
                int same_family = nca->title_id == base->title_id ||
                                  nca->title_id == (base->title_id | 0x800);
                if (nca_is_patch_program(nca) && !same_family)
                    snprintf(nca->reason, sizeof nca->reason,
                             "patch program for another title, ignored");
                else if (nca_is_patch_program(nca))
                    snprintf(nca->reason, sizeof nca->reason,
                             "patch program not selected (older or duplicate update)");
                else if (same_family)
                    snprintf(nca->reason, sizeof nca->reason,
                             "plain program of this title not selected (duplicate base or older update)");
                else if (nca->title_id > base->title_id &&
                         nca->title_id < (base->title_id | 0x800))
                    snprintf(nca->reason, sizeof nca->reason,
                             "additional program index, not program 0");
                else
                    snprintf(nca->reason, sizeof nca->reason,
                             "program for another title, ignored");
                break;
            }
            default: nca->role = "other";
                     snprintf(nca->reason, sizeof nca->reason, "catalogued only");
                     break;
        }
    }
    *base_out = base;
    *update_out = update;
    return 0;
}
// One log line per catalogued NCA: the next selection failure must be
// visible in the log, not guessed from a file count.
static void log_catalogue(dm_mount *m) {
    for (int i = 0; i < m->n_ncas; i++) {
        nca_t *nca = &m->ncas[i];
        char secs[256] = "";
        for (int sidx = 0; sidx < 4; sidx++) {
            section_t *sec = &nca->sec[sidx];
            if (sec->end <= sec->start) continue;
            snprintf(secs + strlen(secs), sizeof secs - strlen(secs),
                     "%s%d:fs%u/enc%u%s", secs[0] ? " " : "", sidx,
                     sec->fs_type, sec->enc_type,
                     sec->fs_type == 0 && sec->enc_type == 4 ? "(BKTR)" : "");
        }
        mlog("mount: catalogue[%d] %s dump=%d title=%016llX content=%s(%u) distribution=%s sections=[%s] role=%s%s%s%s",
             i, nca->entry_name ? nca->entry_name : "?", nca->dump,
             (unsigned long long)nca->title_id,
             content_type_name(nca->content_type), nca->content_type,
             nca->distribution == 1 ? "GameCard" : nca->distribution == 0 ? "Download" : "?",
             secs[0] ? secs : "none", nca->role ? nca->role : "other",
             nca->reason[0] ? " (" : "", nca->reason[0] ? nca->reason : "",
             nca->reason[0] ? ")" : "");
    }
}

dm_mount *dm_mount_open(const char *const *dump_paths, int ndumps, const char *keys_path,
                        char *err, size_t errn) {
    struct timespec t0, t1;
    clock_gettime(CLOCK_MONOTONIC, &t0);
    if (err && errn) err[0] = 0;
    if (!dump_paths || ndumps < 1 || ndumps > 1024) { fail(err, errn, EINVAL, "mount: no dump file given"); return NULL; }
    for (int i = 0; i < ndumps; i++)
        if (!dump_paths[i] || !*dump_paths[i]) { fail(err, errn, EINVAL, "mount: empty dump path"); return NULL; }
    if (!keys_path || !*keys_path) keys_path = getenv("DM_MOUNT_KEYS");
    if (!keys_path || !*keys_path) {
        fail(err, errn, ENOENT, "mount: no prod.keys given (DM_MOUNT_KEYS is unset); the mount cannot read NCA headers without the player's keys");
        return NULL;
    }
    dm_mount *m = calloc(1, sizeof *m);
    if (!m) { fail(err, errn, ENOMEM, "mount: out of memory"); return NULL; }
    pthread_mutex_init(&m->cache_mu, NULL);
    pthread_mutex_init(&m->fail_mu, NULL);
    pthread_mutex_init(&m->pf_mu, NULL);
    pthread_cond_init(&m->pf_cv, NULL);
    // Sistema Dual Fase 3: DM_MOUNT_BLOCK_CACHE_MB explicit wins; unset, the cap
    // scales with the free RAM (MemAvailable) -- 32 MB when little is free or it
    // cannot be read, 64-96 MB when there is room (dm_perf_policy.h).
    const char *cache_env = getenv("DM_MOUNT_BLOCK_CACHE_MB");
    long free_mb = -1;
    FILE *meminfo = fopen("/proc/meminfo", "r");
    if (meminfo) {
        char line[128];
        while (fgets(line, sizeof line, meminfo))
            if (!strncmp(line, "MemAvailable:", 13)) { free_mb = atol(line + 13) / 1024; break; }
        fclose(meminfo);
    }
    long cache_mb = dm_mount_cache_mb(cache_env ? atol(cache_env) : 0, free_mb);
    m->cache_cap = (uint64_t)cache_mb << 20;
    mlog("mount: block cache %ld MB (%s)", cache_mb,
         cache_env ? "DM_MOUNT_BLOCK_CACHE_MB" : "adaptive, from free RAM");
    m->dumps = calloc((size_t)ndumps, sizeof *m->dumps);
    if (!m->dumps) { fail(err, errn, ENOMEM, "mount: out of memory"); dm_mount_close(m); return NULL; }
    m->n_dumps = ndumps;
    for (int i = 0; i < ndumps; i++) m->dumps[i].fd = -1;
    if (load_keys(m, keys_path, err, errn)) { dm_mount_close(m); return NULL; }
    if (!find_key(m, "header_key", 32)) {
        fail(err, errn, ENOENT, "mount: prod.keys has no header_key, which reading any NCA header needs");
        dm_mount_close(m); return NULL;
    }
    for (int i = 0; i < ndumps; i++) {
        m->dumps[i].path = strdup(dump_paths[i]);
        m->dumps[i].fd = open(dump_paths[i], O_RDONLY);
        if (m->dumps[i].fd < 0) {
            fail(err, errn, errno, "mount: cannot open the dump %s (%s)", dump_paths[i], strerror(errno));
            dm_mount_close(m); return NULL;
        }
        if (read_container(&m->dumps[i], err, errn)) { dm_mount_close(m); return NULL; }
    }
    if (catalogue(m, err, errn)) { dm_mount_close(m); return NULL; }
    // Base/update selection (see select_base_update): CNMT first, then
    // the BKTR section shape -- a real update program carries the base
    // title ID, so the old title-...800 rule mounted Wonder's base RomFS
    // under its update modules. DLC data NCAs follow below. An update
    // alone cannot serve: its RomFS is BKTR against the base.
    int n_cnmts = 0;
    cnmt_t *cnmts = read_cnmts(m, &n_cnmts);
    nca_t *update = NULL;
    int selected = select_base_update(m, cnmts, n_cnmts, &m->program, &update);
    free(cnmts);
    log_catalogue(m);
    if (selected == -2) {
        fail(err, errn, EINVAL,
             "mount: %s; the update cannot be mounted from this dump",
             m->selection);
        dm_mount_close(m); return NULL;
    }
    if (selected || !m->program) {
        if (update) fail(err, errn, EOPNOTSUPP,
                         "mount: only an update program NCA (title %016llX) was given; its RomFS is BKTR against the base game -- give the base dump too",
                         (unsigned long long)update->title_id);
        else fail(err, errn, EINVAL, "mount: no base program NCA in the dump(s) given");
        dm_mount_close(m); return NULL;
    }
    m->base_layer = layer_new(m->program);
    if (!m->base_layer) { fail(err, errn, ENOMEM, "mount: out of memory"); dm_mount_close(m); return NULL; }
    if (m->base_layer->romfs_sec < 0 && m->base_layer->exefs_sec < 0) {
        fail(err, errn, EINVAL, "mount: the program NCA has neither a RomFS nor an ExeFS section");
        dm_mount_close(m); return NULL;
    }
    if (layer_open(m, m->base_layer, "base", err, errn)) { dm_mount_close(m); return NULL; }
    m->rom_layer = m->base_layer;
    m->exefs_layer = m->base_layer;
    if (update) {
        m->update_layer = layer_new(update);
        if (!m->update_layer) { fail(err, errn, ENOMEM, "mount: out of memory"); dm_mount_close(m); return NULL; }
        m->update_layer->base = m->base_layer;
        if (layer_open(m, m->update_layer, "update", err, errn)) { dm_mount_close(m); return NULL; }
        m->has_update = 1;
        // The update wins where it brings a filesystem: its RomFS (BKTR
        // overlay or plain) over the base's, its ExeFS over the base's --
        // the same precedence the porter's merged extraction packs.
        if (m->update_layer->romfs_sec >= 0) m->rom_layer = m->update_layer;
        if (m->update_layer->exefs_sec >= 0) m->exefs_layer = m->update_layer;
    }
    for (int i = 0; i < m->n_ncas; i++) {
        nca_t *nca = &m->ncas[i];
        if (nca->content_type != 4 && nca->content_type != 5) continue;   // DLC data/PublicData NCA
        uint64_t app = (nca->title_id & ~0xFFFull) - 0x1000;
        int index = (int)(nca->title_id & 0xFFF);
        if (app != m->program->title_id || index == 0) {
            snprintf(nca->reason, sizeof nca->reason,
                     "data NCA for another title or index 0, not mounted");
            continue;
        }
        int dup = 0;
        for (int j = 0; j < m->n_aoc; j++) if (m->aoc[j].index == index) dup = 1;
        if (dup) {
            // A DLC title with several data NCAs: the first serves its aoc
            // index; merging several RomFS into one index is not done and
            // is said here rather than faked.
            mlog("mount: DLC index %d has another data NCA (%016llX); only the first is mounted for that index",
                 index, (unsigned long long)nca->title_id);
            snprintf(nca->reason, sizeof nca->reason,
                     "second data NCA for DLC index %d, not mounted", index);
            continue;
        }
        layer_t *layer = layer_new(nca);
        if (!layer) { fail(err, errn, ENOMEM, "mount: out of memory"); dm_mount_close(m); return NULL; }
        if (layer->romfs_sec < 0) {
            snprintf(nca->reason, sizeof nca->reason, "DLC data NCA without a RomFS section");
            layer_free(layer); continue;
        }
        char name[64];
        snprintf(name, sizeof name, "DLC %d", index);
        char dlc_err[512] = "";
        if (layer_open(m, layer, name, dlc_err, sizeof dlc_err)) {
            // An unreadable DLC never takes the base game down with it.
            mlog("mount: DLC index %d not mounted: %s", index, dlc_err);
            snprintf(nca->reason, sizeof nca->reason, "DLC index %d unreadable, skipped", index);
            layer_free(layer); continue;
        }
        void *p = realloc(m->aoc, (size_t)(m->n_aoc + 1) * sizeof *m->aoc);
        if (!p) { layer_free(layer); fail(err, errn, ENOMEM, "mount: out of memory"); dm_mount_close(m); return NULL; }
        m->aoc = p;
        nca->role = "dlc";
        m->aoc[m->n_aoc].index = index;
        m->aoc[m->n_aoc].layer = layer;
        m->n_aoc++;
    }
    // DLC indices in order, as the owned list reports them.
    for (int i = 1; i < m->n_aoc; i++) {
        __typeof__(m->aoc[0]) tmp = m->aoc[i];
        int j = i - 1;
        while (j >= 0 && m->aoc[j].index > tmp.index) { m->aoc[j + 1] = m->aoc[j]; j--; }
        m->aoc[j + 1] = tmp;
    }
    for (int i = 0; i < m->n_ncas; i++) {
        nca_t *nca = &m->ncas[i];
        if (nca->content_type != 4 && nca->content_type != 5) continue;
        mlog("mount: catalogue[%d] %s title=%016llX role=%s%s%s%s", i,
             nca->entry_name ? nca->entry_name : "?",
             (unsigned long long)nca->title_id,
             nca->role ? nca->role : "data",
             nca->reason[0] ? " (" : "", nca->reason,
             nca->reason[0] ? ")" : "");
    }
    clock_gettime(CLOCK_MONOTONIC, &t1);
    char info[1024];
    dm_mount_info(m, info, sizeof info);
    mlog("%s; opened in %.1f ms", info,
         (t1.tv_sec - t0.tv_sec) * 1000.0 + (t1.tv_nsec - t0.tv_nsec) / 1e6);
    return m;
}
