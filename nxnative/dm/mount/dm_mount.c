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
#define _GNU_SOURCE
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
    int opened;
} section_t;

typedef struct nca {
    int dump;                   // index into dm_mount.dumps
    uint64_t entry_off, entry_size;
    int is_ncz;
    uint64_t nca_size;          // expanded size
    uint8_t content_type, key_generation, key_area_index;
    uint64_t title_id;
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

struct dm_mount {
    dump_t *dumps; int n_dumps;
    key_ent *keys; int n_keys;
    ticket_t *tickets; int n_tickets;
    nca_t *ncas; int n_ncas, cap_ncas;
    nca_t *program;             // the base program NCA served
    int romfs_sec, exefs_sec;   // section indices in program (-1: none)
    // RomFS index: the two tables in RAM; entries are walked by offset
    uint8_t *dir_table, *file_table;
    uint64_t dir_table_size, file_table_size, romfs_data_off, romfs_size;
    uint64_t n_dirs, n_files;
    // ExeFS index
    struct { char name[64]; uint64_t off, size; } *exefs; int n_exefs;
    // LRU block cache of decrypted/decompressed plaintext blocks
    pthread_mutex_t cache_mu;
    cent_t *buckets[4096];
    cent_t *lru_head, *lru_tail;
    uint64_t cache_bytes, cache_cap;
    uint64_t cache_hits, cache_misses;
    int read_errors_logged;
};

struct dm_mount_file {
    dm_mount *m;
    uint64_t off;               // absolute offset in the program NCA
    uint64_t size;
};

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
        if (name_off >= st && st) { free(ent); return fail(err, errn, EINVAL, "mount: container name past its string table in %s", path); }
        const char *name = st ? strs + name_off : "";
        size_t maxlen = st - name_off, len = 0;
        while (len < maxlen && name[len]) len++;
        entries[i].name = strndup(name, len);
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
        nca->ncz_comp_off[i + 1] = nca->ncz_comp_off[i] + rd32(sz);
    }
    nca->ncz_data_off = at + 24 + (uint64_t)nblocks * 4;
    if (nca->ncz_data_off + nca->ncz_comp_off[nblocks] > nca->entry_off + nca->entry_size)
        return fail(err, errn, EINVAL, "mount: NCZ blocks run past their entry in %s (damaged dump?)", d->path);
    return 0;
}
// Catalogue every readable NCA and ticket in the dumps given.
static int catalogue(dm_mount *m, char *err, size_t errn) {
    int unreadable = 0;
    for (int di = 0; di < m->n_dumps; di++) {
        dump_t *d = &m->dumps[di];
        for (int i = 0; i < d->n_entries; i++) {
            centry *e = &d->entries[i];
            if (ends_with_ci(e->name, ".tik") && strlen(e->name) == 36) {
                ticket_t *t = realloc(m->tickets, (size_t)(m->n_tickets + 1) * sizeof *t);
                if (!t) return fail(err, errn, ENOMEM, "mount: out of memory");
                m->tickets = t;
                ticket_t *tk = &m->tickets[m->n_tickets];
                if (hex_bytes(e->name, 32, tk->rights_id) || e->size > 0x1000) continue;
                tk->data = malloc(e->size ? (size_t)e->size : 1);
                tk->size = (size_t)e->size;
                if (!tk->data || pread_full(d->fd, tk->data, tk->size, e->off)) { free(tk->data); continue; }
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
            if (!parse_nca_header(m, nca, raw)) { unreadable++; continue; }
            m->n_ncas++;   // counted before the NCZ head parse so close frees its tables on that error path too
            if (is_ncz && parse_ncz_head(m, nca, err, errn)) return -1;
        }
    }
    if (unreadable && m->n_ncas)
        mlog("mount: %d NCA entr%s could not be read and were skipped", unreadable, unreadable == 1 ? "y" : "ies");
    if (!m->n_ncas)
        return fail(err, errn, EINVAL,
                    "mount: no NCA header could be read in the dump(s) given (%d unreadable entr%s) -- "
                    "is the header_key in prod.keys the right one?", unreadable, unreadable == 1 ? "y" : "ies");
    return 0;
}

// ---- block cache + plaintext reads ---------------------------------------------
// A cached block is plaintext: for a plain NCA, a 256 KiB slice of the NCA
// with the requested section's part CTR-decrypted; for an NCZ, one
// decompressed block (already plaintext past the 0x4000 head). The fill runs
// under the cache lock: misses serialise, hits are a hash lookup plus the
// copy out, and no reader can see a half-filled block. That is the simple
// correct shape for this phase; parallel fills are a later optimisation if a
// profile ever shows the lock.
typedef int (*fill_fn)(dm_mount *m, void *ctx, uint8_t **out, uint32_t *len);
static int cache_read(dm_mount *m, uint64_t key, uint32_t off_in_block, void *buf, size_t n,
                      fill_fn fill, void *ctx) {
    pthread_mutex_lock(&m->cache_mu);
    cent_t **slot = &m->buckets[(key ^ key >> 23) % 4096];
    cent_t *c;
    for (c = *slot; c && c->key != key; c = c->hnext) {}
    if (c) {
        m->cache_hits++;
        if (c != m->lru_head) {   // move to MRU
            if (c->lprev) c->lprev->lnext = c->lnext;
            if (c->lnext) c->lnext->lprev = c->lprev; else m->lru_tail = c->lprev;
            c->lprev = NULL; c->lnext = m->lru_head;
            if (m->lru_head) m->lru_head->lprev = c;
            m->lru_head = c;
            if (!m->lru_tail) m->lru_tail = c;
        }
    } else {
        m->cache_misses++;
        uint8_t *data = NULL; uint32_t len = 0;
        if (fill(m, ctx, &data, &len)) { pthread_mutex_unlock(&m->cache_mu); return -1; }
        c = malloc(sizeof *c);
        if (!c) { free(data); pthread_mutex_unlock(&m->cache_mu); errno = ENOMEM; return -1; }
        c->key = key; c->data = data; c->len = len;
        c->hnext = *slot; *slot = c;
        c->lprev = NULL; c->lnext = m->lru_head;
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
    if (off_in_block >= c->len) { pthread_mutex_unlock(&m->cache_mu); errno = EIO; return -1; }
    if (n > c->len - off_in_block) n = c->len - off_in_block;
    memcpy(buf, c->data + off_in_block, n);
    pthread_mutex_unlock(&m->cache_mu);
    return (int)n;
}
typedef struct { nca_t *nca; int sec; uint64_t block_off; } plain_fill_ctx;
// Fill one 256 KiB plaintext block of a plain NCA (or an NCZ's encrypted
// head): raw bytes from the dump, with the part inside the section decrypted.
static int fill_plain_block(dm_mount *m, void *vctx, uint8_t **out, uint32_t *len) {
    plain_fill_ctx *ctx = vctx;
    nca_t *nca = ctx->nca;
    section_t *sec = &nca->sec[ctx->sec];
    dump_t *d = &m->dumps[nca->dump];
    uint64_t want = CACHE_BLOCK;
    if (ctx->block_off + want > nca->nca_size) want = nca->nca_size - ctx->block_off;
    if (nca->is_ncz && ctx->block_off + want > NCZ_HEAD) want = NCZ_HEAD - ctx->block_off;
    uint8_t *data = malloc(CACHE_BLOCK);
    if (!data) { errno = ENOMEM; return -1; }
    memset(data, 0, CACHE_BLOCK);
    if (want && pread_full(d->fd, data, (size_t)want, nca->entry_off + ctx->block_off)) {
        free(data); errno = EIO;
        mlog("mount: reading %s at %#llx failed (%s) -- the dump file moved or the storage dropped it?",
             d->path, (unsigned long long)(nca->entry_off + ctx->block_off), strerror(errno));
        return -1;
    }
    // Decrypt the intersection with the section. A plain NCA uses the
    // resolved section key; an NCZ head uses the clear key/counter of the
    // NCZ section table (the bytes before 0x4000 stayed encrypted there).
    uint64_t lo = ctx->block_off > sec->start ? ctx->block_off : sec->start;
    uint64_t hi = ctx->block_off + CACHE_BLOCK < sec->end ? ctx->block_off + CACHE_BLOCK : sec->end;
    if (lo < hi && sec->enc_type == 3) {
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
    if (!bad && comp_len == want) memcpy(data, comp, want);   // stored as it is (nsz: compression did not help)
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
static ssize_t section_read(dm_mount *m, nca_t *nca, int sec_idx, uint64_t abs_off, void *buf, size_t n) {
    uint8_t *p = buf; size_t done = 0;
    while (done < n) {
        uint64_t at = abs_off + done;
        int got;
        if (nca->is_ncz && at >= NCZ_HEAD) {
            uint32_t block = (uint32_t)((at - NCZ_HEAD) / nca->ncz_block_size);
            uint32_t in = (uint32_t)((at - NCZ_HEAD) % nca->ncz_block_size);
            size_t take = nca->ncz_block_size - in; if (take > n - done) take = n - done;
            ncz_fill_ctx ctx = {nca, block};
            uint64_t key = (uint64_t)nca->uid << 40 | 0xFEull << 32 | block;
            got = cache_read(m, key, in, p + done, take, fill_ncz_block, &ctx);
        } else {
            uint64_t block_off = at & ~(uint64_t)(CACHE_BLOCK - 1);
            uint32_t in = (uint32_t)(at - block_off);
            size_t take = CACHE_BLOCK - in; if (take > n - done) take = n - done;
            if (nca->is_ncz && at + take > NCZ_HEAD) take = (size_t)(NCZ_HEAD - at);
            plain_fill_ctx ctx = {nca, sec_idx, block_off};
            uint64_t key = (uint64_t)nca->uid << 40 | (uint64_t)sec_idx << 32 | (uint32_t)(block_off / CACHE_BLOCK);
            got = cache_read(m, key, in, p + done, take, fill_plain_block, &ctx);
        }
        if (got <= 0) return -1;
        done += (size_t)got;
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
static int section_fs_range(dm_mount *m, nca_t *nca, int sec_idx, char *err, size_t errn) {
    section_t *sec = &nca->sec[sec_idx];
    uint64_t sec_size = sec->end - sec->start;
    const uint8_t *hd = sec->fs_header + 8;   // hash_data
    if (sec->hash_type == 1) { sec->fs_off = 0; sec->fs_size = sec_size; return 0; }
    if (sec->hash_type == 3) {   // IVFC (RomFS)
        if (memcmp(hd, "IVFC", 4)) return fail(err, errn, EINVAL, "mount: the RomFS section has no IVFC header (wrong key?)");
        uint32_t levels = rd32(hd + 0xC);
        if (levels < 1 || levels > 6) return fail(err, errn, EINVAL, "mount: IVFC with %u levels", levels);
        uint64_t first_off = 0, first_size = 0, last_off = 0, last_size = 0;
        for (uint32_t i = 0; i < levels; i++) {
            uint64_t off = rd64(hd + 0x10 + i * 0x18), size = rd64(hd + 0x18 + i * 0x18);
            if (!size) continue;
            if (off + size > sec_size) return fail(err, errn, EINVAL, "mount: an IVFC level runs past its section");
            if (!first_size) { first_off = off; first_size = size; }
            last_off = off; last_size = size;
        }
        if (!last_size) return fail(err, errn, EINVAL, "mount: IVFC without a data level");
        // master hash (at hash_data+0xA0) over the first level's hash data
        sha256_ctx sc; sha256_init(&sc);
        uint64_t at = first_off, left = first_size;
        while (left) {
            uint8_t buf[65536]; size_t take = left > sizeof buf ? sizeof buf : (size_t)left;
            if (section_read(m, nca, sec_idx, sec->start + at, buf, take) < 0)
                return fail(err, errn, EIO, "mount: reading the RomFS hash level failed");
            sha256_update(&sc, buf, take); at += take; left -= take;
        }
        uint8_t digest[32]; sha256_final(&sc, digest);
        if (memcmp(digest, hd + 0xA0, 32))
            return fail(err, errn, EINVAL, "mount: the RomFS section's master hash does not match (wrong key or a damaged dump)");
        sec->fs_off = last_off; sec->fs_size = last_size;
        return 0;
    }
    if (sec->hash_type == 2) {   // hierarchical SHA-256 (ExeFS partition FS)
        uint32_t layers = rd32(hd + 0x24);
        if (layers < 1 || layers > 5) return fail(err, errn, EINVAL, "mount: ExeFS hash tree with %u layers", layers);
        uint64_t first_off = rd64(hd + 0x28), first_size = rd64(hd + 0x30);
        uint64_t last_off = rd64(hd + 0x28 + (layers - 1) * 0x10), last_size = rd64(hd + 0x30 + (layers - 1) * 0x10);
        if (first_off + first_size > sec_size || last_off + last_size > sec_size)
            return fail(err, errn, EINVAL, "mount: an ExeFS hash layer runs past its section");
        sha256_ctx sc; sha256_init(&sc);
        uint64_t at = first_off, left = first_size;
        while (left) {
            uint8_t buf[65536]; size_t take = left > sizeof buf ? sizeof buf : (size_t)left;
            if (section_read(m, nca, sec_idx, sec->start + at, buf, take) < 0)
                return fail(err, errn, EIO, "mount: reading the ExeFS hash layer failed");
            sha256_update(&sc, buf, take); at += take; left -= take;
        }
        uint8_t digest[32]; sha256_final(&sc, digest);
        if (memcmp(digest, hd, 32))
            return fail(err, errn, EINVAL, "mount: the ExeFS section's master hash does not match (wrong key or a damaged dump)");
        sec->fs_off = last_off + last_size;
        sec->fs_size = sec_size - sec->fs_off;
        return 0;
    }
    return fail(err, errn, EOPNOTSUPP, "mount: section hash type %u is not read yet", sec->hash_type);
}
// Open one section of the program NCA: checks, key resolution (the section's
// own hash/magic validates the candidate), filesystem location.
static int open_section(dm_mount *m, nca_t *nca, int sec_idx, const char *what, char *err, size_t errn) {
    section_t *sec = &nca->sec[sec_idx];
    if (sec->end <= sec->start || sec->end > nca->nca_size)
        return fail(err, errn, EINVAL, "mount: the %s section runs past its NCA", what);
    uint8_t digest[32];
    sha256(sec->fs_header, SECTOR, digest);
    if (memcmp(digest, nca->fs_hashes[sec_idx], 32))
        return fail(err, errn, EINVAL, "mount: the %s section header's SHA-256 does not match the NCA header (damaged dump)", what);
    if (rd64(sec->fs_header + 0x148) || rd64(sec->fs_header + 0x178))
        return fail(err, errn, EOPNOTSUPP, "mount: the %s section is sparse/compressed, which the mount does not read yet", what);
    if (sec->enc_type == 4 && !nca->is_ncz)
        return fail(err, errn, EOPNOTSUPP,
                    "mount: the %s section is BKTR (an update's section); reading it needs the base+update overlay, a later phase", what);
    if (sec->enc_type != 1 && sec->enc_type != 3 && !(sec->enc_type == 4 && nca->is_ncz))
        return fail(err, errn, EOPNOTSUPP, "mount: the %s section's encryption type %u is not read yet", what, sec->enc_type);
    uint32_t generation = rd32(sec->fs_header + 0x140), secure = rd32(sec->fs_header + 0x144);
    sec->nonce[0] = generation >> 24; sec->nonce[1] = generation >> 16; sec->nonce[2] = generation >> 8; sec->nonce[3] = generation;
    sec->nonce[4] = secure >> 24; sec->nonce[5] = secure >> 16; sec->nonce[6] = secure >> 8; sec->nonce[7] = secure;
    // Candidates: none needed for an unencrypted section or an NCZ (its
    // plaintext is what decompresses; the head keys ride in its table).
    key_cand cands[2]; int ncands = 1;
    memset(cands, 0, sizeof cands);
    if (sec->enc_type == 3 && !nca->is_ncz) {
        char missing[64];
        ncands = section_key_candidates(m, nca, cands, 2, missing, sizeof missing, err, errn);
        if (ncands < 0) return -1;
    }
    char last_err[512] = "";
    for (int i = 0; i < ncands; i++) {
        memcpy(sec->key, cands[i].key, 16);
        char cand_err[512] = "";
        if (section_fs_range(m, nca, sec_idx, cand_err, sizeof cand_err) == 0) {
            // The filesystem's own magic is the last check (a hashless section
            // has no master hash to prove the key with).
            uint8_t magic[0x50];
            uint64_t at = sec->start + sec->fs_off;
            if (sec->fs_size >= sizeof magic && section_read(m, nca, sec_idx, at, magic, sizeof magic) == sizeof magic) {
                int ok = sec->fs_type == 0 ? rd64(magic) == 0x50 : !memcmp(magic, "PFS0", 4);
                if (ok) { sec->opened = 1; wipe(cands, sizeof cands); return 0; }
                snprintf(cand_err, sizeof cand_err, "mount: the %s filesystem does not start where its section says (wrong key?)", what);
            } else snprintf(cand_err, sizeof cand_err, "mount: the %s section is too small to hold a filesystem", what);
        }
        snprintf(last_err, sizeof last_err, "%s", cand_err);
        // A wrong candidate cached decrypted blocks under this section: drop
        // them before the next candidate (or a later retry) reads them back.
        pthread_mutex_lock(&m->cache_mu);
        for (int b = 0; b < 4096; b++) {
            cent_t **slot = &m->buckets[b];
            while (*slot) {
                cent_t *c = *slot;
                if ((c->key >> 40) == (uint64_t)nca->uid && ((c->key >> 32) & 0xFF) == (uint64_t)sec_idx) {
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
static int romfs_dir_at(dm_mount *m, uint32_t at, romfs_dir *out, const char **name) {
    if (at == ROMFS_NONE || (uint64_t)at + 0x18 > m->dir_table_size) return -1;
    const uint8_t *p = m->dir_table + at;
    out->parent = rd32(p); out->sibling = rd32(p + 4); out->child_dir = rd32(p + 8);
    out->child_file = rd32(p + 12); out->hash_next = rd32(p + 16); out->name_size = rd32(p + 20);
    if ((uint64_t)at + 0x18 + out->name_size > m->dir_table_size || out->name_size > 0x300) return -1;
    *name = (const char *)p + 0x18;
    return 0;
}
static int romfs_file_at(dm_mount *m, uint32_t at, romfs_file *out, const char **name) {
    if (at == ROMFS_NONE || (uint64_t)at + 0x20 > m->file_table_size) return -1;
    const uint8_t *p = m->file_table + at;
    out->parent = rd32(p); out->sibling = rd32(p + 4);
    out->off = rd64(p + 8); out->size = rd64(p + 16);
    out->hash_next = rd32(p + 24); out->name_size = rd32(p + 28);
    if ((uint64_t)at + 0x20 + out->name_size > m->file_table_size || out->name_size > 0x300) return -1;
    if (m->romfs_data_off + out->off + out->size > m->romfs_size) return -1;
    *name = (const char *)p + 0x20;
    return 0;
}
static int parse_romfs(dm_mount *m, char *err, size_t errn) {
    nca_t *nca = m->program;
    section_t *sec = &nca->sec[m->romfs_sec];
    uint8_t header[0x50];
    if (section_read(m, nca, m->romfs_sec, sec->start + sec->fs_off, header, sizeof header) != sizeof header)
        return fail(err, errn, EIO, "mount: reading the RomFS header failed");
    if (rd64(header) != 0x50) return fail(err, errn, EINVAL, "mount: not a RomFS header in the program section");
    uint64_t dir_off = rd64(header + 24), dir_size = rd64(header + 32);
    uint64_t file_off = rd64(header + 56), file_size = rd64(header + 64);
    m->romfs_data_off = rd64(header + 72);
    m->romfs_size = sec->fs_size;
    if (dir_off + dir_size > sec->fs_size || file_off + file_size > sec->fs_size ||
        dir_size > MAX_TABLE_BYTES || file_size > MAX_TABLE_BYTES || m->romfs_data_off > sec->fs_size)
        return fail(err, errn, EINVAL, "mount: RomFS tables run past their section");
    m->dir_table = malloc(dir_size ? (size_t)dir_size : 1);
    m->file_table = malloc(file_size ? (size_t)file_size : 1);
    if (!m->dir_table || !m->file_table) return fail(err, errn, ENOMEM, "mount: out of memory for the RomFS index");
    m->dir_table_size = dir_size; m->file_table_size = file_size;
    if (section_read(m, nca, m->romfs_sec, sec->start + sec->fs_off + dir_off, m->dir_table, (size_t)dir_size) != (ssize_t)dir_size ||
        section_read(m, nca, m->romfs_sec, sec->start + sec->fs_off + file_off, m->file_table, (size_t)file_size) != (ssize_t)file_size)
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
        if (romfs_dir_at(m, at, &d, &name)) { bad = 1; break; }
        m->n_dirs++;
        for (uint32_t f = d.child_file; f != ROMFS_NONE;) {
            romfs_file fe; const char *fname;
            if (++steps > step_cap || romfs_file_at(m, f, &fe, &fname)) { bad = 1; break; }
            m->n_files++;
            f = fe.sibling;
        }
        for (uint32_t sub = d.child_dir; sub != ROMFS_NONE && !bad;) {
            romfs_dir sd; const char *sname;
            if (++steps > step_cap || romfs_dir_at(m, sub, &sd, &sname)) { bad = 1; break; }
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
static int romfs_lookup(dm_mount *m, const char *path, uint32_t *dir_at, uint32_t *file_at) {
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
            if (romfs_dir_at(m, dir, &d, &name) || d.parent == ROMFS_NONE) { errno = ENOENT; return -1; }
            dir = d.parent;
            p = end ? end : p + len;
            continue;
        }
        romfs_dir d; const char *name;
        if (romfs_dir_at(m, dir, &d, &name)) { errno = EIO; return -1; }
        uint32_t found_dir = ROMFS_NONE, found_file = ROMFS_NONE;
        for (uint32_t sub = d.child_dir; sub != ROMFS_NONE;) {
            romfs_dir sd; const char *sname;
            if (romfs_dir_at(m, sub, &sd, &sname)) { errno = EIO; return -1; }
            if (sd.name_size == len && !memcmp(sname, p, len)) { found_dir = sub; break; }
            sub = sd.sibling;
        }
        if (found_dir == ROMFS_NONE && last) {
            for (uint32_t f = d.child_file; f != ROMFS_NONE;) {
                romfs_file fe; const char *fname;
                if (romfs_file_at(m, f, &fe, &fname)) { errno = EIO; return -1; }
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
int dm_mount_stat(dm_mount *m, const char *path, dm_mount_entry *out) {
    if (!m || m->romfs_sec < 0) { errno = EINVAL; return -1; }
    uint32_t dir, file;
    if (romfs_lookup(m, path, &dir, &file)) return -1;
    if (file != ROMFS_NONE) {
        romfs_file fe; const char *name;
        if (romfs_file_at(m, file, &fe, &name)) { errno = EIO; return -1; }
        out->is_dir = 0; out->size = fe.size;
    } else { out->is_dir = 1; out->size = 0; }
    return 0;
}
int dm_mount_list(dm_mount *m, const char *dir_path,
                  int (*cb)(void *, const char *, int, uint64_t), void *ctx) {
    if (!m || m->romfs_sec < 0) { errno = EINVAL; return -1; }
    uint32_t dir, file;
    if (romfs_lookup(m, dir_path, &dir, &file)) return -1;
    if (file != ROMFS_NONE) { errno = ENOTDIR; return -1; }
    romfs_dir d; const char *name;
    if (romfs_dir_at(m, dir, &d, &name)) { errno = EIO; return -1; }
    char buf[0x301];
    for (uint32_t sub = d.child_dir; sub != ROMFS_NONE;) {
        romfs_dir sd; const char *sname;
        if (romfs_dir_at(m, sub, &sd, &sname)) { errno = EIO; return -1; }
        memcpy(buf, sname, sd.name_size); buf[sd.name_size] = 0;
        if (cb(ctx, buf, 1, 0)) return 0;
        sub = sd.sibling;
    }
    for (uint32_t f = d.child_file; f != ROMFS_NONE;) {
        romfs_file fe; const char *fname;
        if (romfs_file_at(m, f, &fe, &fname)) { errno = EIO; return -1; }
        memcpy(buf, fname, fe.name_size); buf[fe.name_size] = 0;
        if (cb(ctx, buf, 0, fe.size)) return 0;
        f = fe.sibling;
    }
    return 0;
}
dm_mount_file *dm_mount_open_file(dm_mount *m, const char *path, uint64_t *size_out) {
    if (!m || m->romfs_sec < 0) { errno = EINVAL; return NULL; }
    uint32_t dir, file;
    if (romfs_lookup(m, path, &dir, &file)) return NULL;
    if (file == ROMFS_NONE) { errno = EISDIR; return NULL; }
    romfs_file fe; const char *name;
    if (romfs_file_at(m, file, &fe, &name)) { errno = EIO; return NULL; }
    dm_mount_file *f = malloc(sizeof *f);
    if (!f) { errno = ENOMEM; return NULL; }
    section_t *sec = &m->program->sec[m->romfs_sec];
    f->m = m;
    f->off = sec->start + sec->fs_off + m->romfs_data_off + fe.off;
    f->size = fe.size;
    if (size_out) *size_out = fe.size;
    return f;
}
ssize_t dm_mount_file_pread(dm_mount_file *f, uint64_t off, void *buf, size_t n) {
    if (!f) { errno = EINVAL; return -1; }
    if (off >= f->size) return 0;
    if (n > f->size - off) n = (size_t)(f->size - off);
    ssize_t r = section_read(f->m, f->m->program, f->m->romfs_sec, f->off + off, buf, n);
    if (r < 0 && f->m->read_errors_logged < 8) {
        int e = errno;
        f->m->read_errors_logged++;
        mlog("mount: a RomFS read at %#llx+%zu failed (%s)", (unsigned long long)off, n, strerror(e));
        errno = e;
    }
    return r;
}
void dm_mount_file_close(dm_mount_file *f) { free(f); }
ssize_t dm_mount_pread(dm_mount *m, const char *path, uint64_t off, void *buf, size_t n) {
    dm_mount_file *f = dm_mount_open_file(m, path, NULL);
    if (!f) return -1;
    ssize_t r = dm_mount_file_pread(f, off, buf, n);
    int e = errno;
    dm_mount_file_close(f);
    errno = e;
    return r;
}

// ---- ExeFS index -------------------------------------------------------------------
static int parse_exefs(dm_mount *m, char *err, size_t errn) {
    nca_t *nca = m->program;
    section_t *sec = &nca->sec[m->exefs_sec];
    uint64_t base = sec->start + sec->fs_off;
    uint8_t head[16];
    if (sec->fs_size < sizeof head || section_read(m, nca, m->exefs_sec, base, head, sizeof head) != sizeof head ||
        memcmp(head, "PFS0", 4))
        return fail(err, errn, EINVAL, "mount: the ExeFS does not start with a PFS0 table");
    uint32_t n = rd32(head + 4), st = rd32(head + 8);
    if (n > 1024 || 16 + (uint64_t)n * 0x18 + st > sec->fs_size)
        return fail(err, errn, EINVAL, "mount: implausible ExeFS table (%u modules)", n);
    uint8_t *table = malloc((size_t)n * 0x18 + st + 1);
    if (!table) return fail(err, errn, ENOMEM, "mount: out of memory");
    if (section_read(m, nca, m->exefs_sec, base + 16, table, (size_t)n * 0x18 + st) != (ssize_t)((size_t)n * 0x18 + st)) {
        free(table); return fail(err, errn, EIO, "mount: reading the ExeFS table failed");
    }
    m->exefs = calloc(n ? n : 1, sizeof *m->exefs);
    if (!m->exefs) { free(table); return fail(err, errn, ENOMEM, "mount: out of memory"); }
    uint64_t data = base + 16 + (uint64_t)n * 0x18 + st;
    for (uint32_t i = 0; i < n; i++) {
        const uint8_t *e = table + (size_t)i * 0x18;
        uint64_t off = rd64(e), size = rd64(e + 8);
        uint32_t name_off = rd32(e + 16);
        if (name_off >= st && st) { free(table); return fail(err, errn, EINVAL, "mount: ExeFS name past its string table"); }
        const char *name = st ? (const char *)table + (size_t)n * 0x18 + name_off : "";
        size_t maxlen = st - name_off, len = 0;
        while (len < maxlen && name[len]) len++;
        if (len >= sizeof m->exefs[0].name) len = sizeof m->exefs[0].name - 1;
        memcpy(m->exefs[i].name, name, len); m->exefs[i].name[len] = 0;
        if (data + off + size > base + sec->fs_size) { free(table); return fail(err, errn, EINVAL, "mount: ExeFS module %s runs past its section", m->exefs[i].name); }
        m->exefs[i].off = data + off;
        m->exefs[i].size = size;
        m->n_exefs++;
    }
    free(table);
    return 0;
}
int dm_mount_exefs_list(dm_mount *m, int (*cb)(void *, const char *, int, uint64_t), void *ctx) {
    if (!m || m->exefs_sec < 0) { errno = EINVAL; return -1; }
    for (int i = 0; i < m->n_exefs; i++)
        if (cb(ctx, m->exefs[i].name, 0, m->exefs[i].size)) return 0;
    return 0;
}
ssize_t dm_mount_exefs_pread(dm_mount *m, const char *name, uint64_t off, void *buf, size_t n,
                             uint64_t *size_out) {
    if (!m || m->exefs_sec < 0) { errno = EINVAL; return -1; }
    for (int i = 0; i < m->n_exefs; i++) {
        if (strcmp(m->exefs[i].name, name)) continue;
        if (size_out) *size_out = m->exefs[i].size;
        if (off >= m->exefs[i].size) return 0;
        if (n > m->exefs[i].size - off) n = (size_t)(m->exefs[i].size - off);
        return section_read(m, m->program, m->exefs_sec, m->exefs[i].off + off, buf, n);
    }
    errno = ENOENT;
    return -1;
}

// ---- open / close ---------------------------------------------------------------------
uint64_t dm_mount_title_id(const dm_mount *m) { return m && m->program ? m->program->title_id : 0; }
int dm_mount_has_romfs(const dm_mount *m) { return m && m->romfs_sec >= 0; }
// The hash table size of the RomFS builder, as hle_fs.c sizes the same cache
// for a folder RomFS: 3 below 3 entries, odd below 19, else the next number
// with no prime factor up to 17.
static uint64_t romfs_buckets(uint64_t n) {
    if (n < 3) return 3;
    if (n < 19) return n | 1;
    while (!(n % 2 && n % 3 && n % 5 && n % 7 && n % 11 && n % 13 && n % 17)) n++;
    return n;
}
uint64_t dm_mount_romfs_work_size(const dm_mount *m) {
    if (!dm_mount_has_romfs(m)) return 0;
    // The tables as parsed are the entries and names the real cache holds.
    return 4 * romfs_buckets(m->n_dirs) + m->dir_table_size +
           4 * romfs_buckets(m->n_files) + m->file_table_size;
}
void dm_mount_info(const dm_mount *m, char *buf, size_t n) {
    if (!m || !m->program) { snprintf(buf, n, "mount: not open"); return; }
    int updates = 0, dlc = 0, control = 0;
    for (int i = 0; i < m->n_ncas; i++) {
        uint64_t low = m->ncas[i].title_id & 0xFFF;
        if (m->ncas[i].content_type == 2) control++;
        else if (m->ncas[i].content_type == 0 && low == 0x800) updates++;
        else if (low) dlc++;
    }
    snprintf(buf, n,
             "mount: title %016llX from %s, RomFS %llu files in %llu dirs, ExeFS %d modules, "
             "block cache %llu MB (hits %llu, misses %llu); catalogued besides the base: %d update, %d DLC, %d control NCA(s)",
             (unsigned long long)m->program->title_id, m->dumps[m->program->dump].path,
             (unsigned long long)m->n_files, (unsigned long long)m->n_dirs, m->n_exefs,
             (unsigned long long)(m->cache_cap >> 20),
             (unsigned long long)m->cache_hits, (unsigned long long)m->cache_misses,
             updates, dlc, control);
}
void dm_mount_close(dm_mount *m) {
    if (!m) return;
    for (int b = 0; b < 4096; b++) {
        cent_t *c = m->buckets[b];
        while (c) { cent_t *next = c->hnext; free(c->data); free(c); c = next; }
    }
    pthread_mutex_destroy(&m->cache_mu);
    free(m->dir_table); free(m->file_table); free(m->exefs);
    for (int i = 0; i < m->n_ncas; i++) {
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
dm_mount *dm_mount_open(const char *const *dump_paths, int ndumps, const char *keys_path,
                        char *err, size_t errn) {
    struct timespec t0, t1;
    clock_gettime(CLOCK_MONOTONIC, &t0);
    if (err && errn) err[0] = 0;
    if (!dump_paths || ndumps < 1) { fail(err, errn, EINVAL, "mount: no dump file given"); return NULL; }
    if (!keys_path || !*keys_path) keys_path = getenv("DM_MOUNT_KEYS");
    if (!keys_path || !*keys_path) {
        fail(err, errn, ENOENT, "mount: no prod.keys given (DM_MOUNT_KEYS is unset); the mount cannot read NCA headers without the player's keys");
        return NULL;
    }
    dm_mount *m = calloc(1, sizeof *m);
    if (!m) { fail(err, errn, ENOMEM, "mount: out of memory"); return NULL; }
    pthread_mutex_init(&m->cache_mu, NULL);
    m->romfs_sec = m->exefs_sec = -1;
    const char *cache_env = getenv("DM_MOUNT_BLOCK_CACHE_MB");
    long cache_mb = cache_env ? atol(cache_env) : 32;
    if (cache_mb < 1) cache_mb = 1;
    if (cache_mb > 512) cache_mb = 512;
    m->cache_cap = (uint64_t)cache_mb << 20;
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
    // The base program NCA: content type program, title ID ending 000. An
    // update program NCA alone cannot serve (its RomFS is BKTR against the
    // base); DLC/control/meta are catalogued for later phases.
    nca_t *update = NULL;
    for (int i = 0; i < m->n_ncas; i++) {
        nca_t *nca = &m->ncas[i];
        if (nca->content_type != 0) continue;
        if ((nca->title_id & 0xFFF) == 0) { m->program = nca; break; }
        if ((nca->title_id & 0xFFF) == 0x800) update = nca;
    }
    if (!m->program) {
        if (update) fail(err, errn, EOPNOTSUPP,
                         "mount: only an update program NCA (title %016llX) was given; its RomFS is BKTR against the base game, "
                         "which needs the base+update overlay of a later phase -- give the base dump too",
                         (unsigned long long)update->title_id);
        else fail(err, errn, EINVAL, "mount: no base program NCA in the dump(s) given");
        dm_mount_close(m); return NULL;
    }
    for (int i = 0; i < 4; i++) {
        section_t *sec = &m->program->sec[i];
        if (sec->end <= sec->start) continue;
        if (sec->fs_type == 0 && m->romfs_sec < 0) m->romfs_sec = i;
        if (sec->fs_type == 1 && m->exefs_sec < 0) m->exefs_sec = i;
    }
    if (m->romfs_sec < 0 && m->exefs_sec < 0) {
        fail(err, errn, EINVAL, "mount: the program NCA has neither a RomFS nor an ExeFS section");
        dm_mount_close(m); return NULL;
    }
    if (m->exefs_sec >= 0 &&
        (open_section(m, m->program, m->exefs_sec, "ExeFS", err, errn) || parse_exefs(m, err, errn))) {
        dm_mount_close(m); return NULL;
    }
    if (m->romfs_sec >= 0 &&
        (open_section(m, m->program, m->romfs_sec, "RomFS", err, errn) || parse_romfs(m, err, errn))) {
        dm_mount_close(m); return NULL;
    }
    clock_gettime(CLOCK_MONOTONIC, &t1);
    char info[1024];
    dm_mount_info(m, info, sizeof info);
    mlog("%s; opened in %.1f ms", info,
         (t1.tv_sec - t0.tv_sec) * 1000.0 + (t1.tv_nsec - t0.tv_nsec) / 1e6);
    return m;
}
