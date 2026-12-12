// Services whose client a game links into its own main (nn::sf::hipc): Animal Crossing: New Horizons 3.0.3 carries the clients of olsc:u (cloud save data backup settings,
// main+0x404bc6c) and npns (push notifications). The SDK's client code connects through sm (an abort in sm::Initialize under InitializeHipcServiceResolution, from main+0x5b8198) and talks
// HIPC through svcSendSyncRequest; the host has neither. It hands out sessions of its own instead and answers each request in the message buffer, for the services listed in sf_served:
// success, the output data zeroed, no objects or handles. For olsc that reads as "backup off for every user", so the game leaves the settings alone (main+0x2809c8c asks per user and
// switches backup off where it is on). Any other service name gets the same safe answer -- a host session, empty success -- with a red line naming it (universal layer, Fase 1/2:
// a game without a profile must not die at boot on a service nobody has recreated yet; the log says which service it asked for, and each command on it is logged once below).
// A command that expects a handle or an object back receives none; if a game cannot live with that, its log names the service and the command to recreate first.
// The SDK's own client functions are taken over where they reach the kernel (their calls inside sdk go through its PLT): the session manager's CreateNewSession runs natively on
// DuplicateSession, and ConvertToDomainImpl on QueryPointerBufferSize and ConvertSessionToDomain. DM_SF_TRACE=1 dumps every request.
// Bluetooth clients also connect at boot (Scarlet 4.0.0 aborts in InitializeBle without bt). bt and btm:u expose no remote devices: acquisition returns real, unsignalled
// kernel events, scans return no devices, and connection/GATT operations fail. The command layouts are libnx's bt.c / btmu.c; no Android Bluetooth access is implied.
// Message layout (Atmosphère / libnx): HIPC header {u16 type, counts of X / A / B / W descriptors; u32 data words, receive list, special header flag}, the special header and descriptors,
// then the data words, whose CMIF part starts 16-byte aligned to the buffer: in a domain session the domain header {u8 type, u8 objects, u16 size, u32 object, u32, u32 token} first,
// then {"SFCI", version, command, token} and the arguments. The response is the same with {u32 objects, 3 × u32} and {"SFCO", version, result, token}
#include "hle.h"
#include <pthread.h>

#define SF_H0 0xd0000u   // session handles: outside the kernel handle table (0x1000 + slot, 4096 slots, hle_thread.c)
#define SF_MAX 512   // a game without a profile may connect to every service it links a client for, and duplicate sessions; 64 died on it
#define SF_SEEN 16   // object/command pairs remembered per session for the log-once rule (one slot logged alternating commands every time)
static struct { char name[16]; int used, domain, served; unsigned seen[SF_SEEN], nseen; } g_sf[SF_MAX];   // served: in sf_served (recreated); else the safe empty answer
static pthread_mutex_t g_sf_mu = PTHREAD_MUTEX_INITIALIZER;
static const char *const sf_served[] = {"olsc:u", "bt", "btm:u"};
int svc_thread(int num, uint64_t *regs);

static uint32_t sf_event(void) {
    uint64_t r[32] = {0}; svc_thread(0x45, r); uint32_t read = (uint32_t)r[2];
    r[0] = r[1]; svc_thread(0x16, r);   // no producer: close the write end; the client owns the read end
    return read;
}

static int sf_slot(uint32_t h) {
    unsigned i = h - SF_H0;
    return i < SF_MAX && g_sf[i].used ? (int)i : -1;
}
static uint32_t sf_new(const char *name, int domain) {
    pthread_mutex_lock(&g_sf_mu);
    unsigned i = 0; while (i < SF_MAX && g_sf[i].used) i++;
    if (i == SF_MAX) die("sf: more than %d host service sessions", SF_MAX);
    strlcpy(g_sf[i].name, name, sizeof g_sf[i].name); g_sf[i].used = 1; g_sf[i].domain = domain; g_sf[i].nseen = 0;
    g_sf[i].served = 0;
    for (size_t k = 0; k < sizeof sf_served / sizeof *sf_served; k++)
        if (!strcmp(g_sf[i].name, sf_served[k])) g_sf[i].served = 1;
    if (!strcmp(g_sf[i].name, "btm:core")) g_sf[i].served = 1;   // btm:u's child object, answered below
    pthread_mutex_unlock(&g_sf_mu);
    return SF_H0 + i;
}

HLE_FORCE("_ZN2nn2sf4hipc31InitializeHipcServiceResolutionEv", "service name resolution (connects to sm); the host resolves the names it serves itself", Result, h_sf_InitRes, void) { return RES_OK; }
HLE_FORCE("_ZN2nn2sf4hipc29FinalizeHipcServiceResolutionEv", "service name resolution (sm)", void, h_sf_FinRes, void) {}
HLE_FORCE("_ZN2nn2sf4hipc20ConnectToHipcServiceEPNS_3svc6HandleEPKc", "connect to a service through sm → a host session for the services the host serves", Result, h_sf_Connect,
          uint32_t *out, const char *name) {
    for (size_t k = 0; k < sizeof sf_served / sizeof *sf_served; k++)
        if (!strncmp(name, sf_served[k], 8)) { *out = sf_new(sf_served[k], 0); LOG("sf: %s → host session %#x", sf_served[k], *out); return RES_OK; }
    // Not recreated yet: the safe answer (a host session; every command empty success, logged once) instead of sm's refusal,
    // so the game keeps loading and the log names the missing service. The name is the game's own, whole, not sm's 8 bytes.
    *out = sf_new(name, 0);
    LOG("[RED] sf: the game connects to service %s itself, which the host does not serve yet; answering with safe empty responses so it can continue (host session %#x)", name, *out);
    return RES_OK;
}
HLE_FORCE("_ZN2nn2sf4hipc24CloseClientSessionHandleENS_3svc6HandleE", "close a session (kernel handle) → the host session", void, h_sf_Close, uint32_t h) {
    int i = sf_slot(h);
    if (i < 0) { LOG("[RED] sf: CloseClientSessionHandle on %#x, not a host session", h); return; }
    pthread_mutex_lock(&g_sf_mu); g_sf[i].used = 0; pthread_mutex_unlock(&g_sf_mu);
}
// Control requests: the pointer buffer is the server's receive buffer for X descriptors (none: the host reads them in place), the domain conversion makes the session's object 1, a duplicate
// is a new session to the same object
HLE_FORCE("_ZN2nn2sf4hipc6client22QueryPointerBufferSizeEPtNS_3svc6HandleE", "control request: pointer buffer size of a session → 0 for a host session", Result, h_sf_PtrBuf, uint16_t *out, uint32_t h) {
    if (sf_slot(h) < 0) { LOG("[RED] sf: QueryPointerBufferSize on %#x, not a host session", h); return RES_FAIL; }
    *out = 0; return RES_OK;
}
HLE_FORCE("_ZN2nn2sf4hipc6client22ConvertSessionToDomainEPNS0_4cmif18CmifDomainObjectIdENS_3svc6HandleE", "control request: convert a session to a domain → the host session's object 1", Result, h_sf_ToDomain,
          uint32_t *out, uint32_t h) {
    int i = sf_slot(h);
    if (i < 0) { LOG("[RED] sf: ConvertSessionToDomain on %#x, not a host session", h); return RES_FAIL; }
    g_sf[i].domain = 1; *out = 1; return RES_OK;
}
HLE_FORCE("_ZN2nn2sf4hipc6client16DuplicateSessionEPNS_3svc6HandleES4_", "control request: clone a session → a new host session to the same service", Result, h_sf_Dup, uint32_t *out, uint32_t h) {
    int i = sf_slot(h);
    if (i < 0) { LOG("[RED] sf: DuplicateSession on %#x, not a host session", h); return RES_FAIL; }
    *out = sf_new(g_sf[i].name, g_sf[i].domain); return RES_OK;
}
HLE_FORCE("_ZN2nn2sf4hipc6client18DuplicateSessionExEPNS_3svc6HandleES4_j", "control request: clone a session (with a tag) → a new host session to the same service", Result, h_sf_DupEx,
          uint32_t *out, uint32_t h, unsigned tag) { (void)tag; return h_sf_Dup(out, h); }

HLE_FORCE("_ZN2nn2sf4hipc15SendSyncRequestENS_3svc6HandleEPvm", "send a request on a session (svcSendSyncRequest) → answered by the host for its sessions", Result, h_sf_Send,
          uint32_t h, uint32_t *m, uint64_t size) {
    int i = sf_slot(h);
    if (i < 0 || size < 0x40) { LOG("[RED] sf: SendSyncRequest on %#x (%llu bytes), not a host session", h, (unsigned long long)size); return 0xe401u; }   // kernel ResultInvalidHandle
    uint8_t *base = (uint8_t *)m;
    unsigned type = m[0] & 0xffff, nx = m[0] >> 16 & 15, nabw = (m[0] >> 20 & 15) + (m[0] >> 24 & 15) + (m[0] >> 28 & 15), ndw = m[1] & 0x3ff;
    uint32_t *p = m + 2;
    if (m[1] >> 31) { uint32_t sh = *p++; p += (sh & 1 ? 2 : 0) + (sh >> 1 & 15) + (sh >> 5 & 15); }   // special header: process ID, copy and move handles
    p += nx * 2 + nabw * 3;
    size_t data = (size_t)((uint8_t *)p - base), cm = (data + 15) & ~(size_t)15;
    int dom = g_sf[i].domain && (type == 4 || type == 6);
    unsigned dtype = dom ? base[cm] : 1, obj = dom ? *(uint32_t *)(base + cm + 4) : 0;
    size_t hin = cm + (dom ? 16 : 0);
    if (hin + 16 > size || data + ndw * 4 > size) { LOG("[RED] sf: %s: request of %u data words does not fit %llu bytes", g_sf[i].name, ndw, (unsigned long long)size); return 0xe401u; }
    uint32_t magic = *(uint32_t *)(base + hin), ver = *(uint32_t *)(base + hin + 4), cmd = *(uint32_t *)(base + hin + 8);
    static int trace = -1; if (trace < 0) trace = getenv("DM_SF_TRACE") && atoi(getenv("DM_SF_TRACE"));
    if (trace) { char hx[3 * 0x80 + 1] = ""; for (unsigned k = 0; k < 0x80 && k < size; k++) snprintf(hx + 3 * k, 4, "%02x ", base[k]); LOG("sf: %s request: %s", g_sf[i].name, hx); }
    if (type != 4 && type != 6) { LOG("[RED] sf: %s: HIPC message type %u not served", g_sf[i].name, type); return 0xe401u; }
    if (dtype == 2) { memset(base, 0, 16); return RES_OK; }   // a domain object closed: nothing to answer
    if (magic != 0x49434653) { LOG("[RED] sf: %s: request without SFCI (%#x)", g_sf[i].name, magic); return 0xe401u; }
    unsigned key = (obj & 0xff) << 16 | (cmd & 0xffff) | 1u << 24;   // log each object / command once (the top bit: key 0 is a real pair)
    pthread_mutex_lock(&g_sf_mu);
    int first = 1;
    for (unsigned s = 0; s < g_sf[i].nseen && s < SF_SEEN; s++) if (g_sf[i].seen[s] == key) first = 0;
    if (first) g_sf[i].seen[g_sf[i].nseen++ % SF_SEEN] = key;   // a ring: past SF_SEEN pairs the oldest is forgotten and logs once more
    pthread_mutex_unlock(&g_sf_mu);
    uint32_t handle = 0, special = 0, child = 0; int acquired = 0; Result result = RES_OK;
    if (!strcmp(g_sf[i].name, "bt")) {
        if (cmd == 9) { handle = sf_event(); special = 2; }   // RegisterBleEvent: one copied event handle
        else result = RES_FAIL;   // no connected GATT peers or pending LE events
    } else if (!strcmp(g_sf[i].name, "btm:u") && (!dom || obj == 1)) {
        if (cmd == 0) {   // IBtmUser::GetCore: a domain object, or one moved session handle
            if (dom) child = 2;
            else { handle = sf_new("btm:core", 0); special = 0x20; }
        } else result = RES_FAIL;
    } else if (!strcmp(g_sf[i].name, "btm:core") || (!strcmp(g_sf[i].name, "btm:u") && obj == 2)) {
        switch (cmd) {
        case 0: case 17: case 21: case 26: case 33:   // scan, connection, pairing, discovery and MTU events
            handle = sf_event(); special = 2; acquired = 1; break;
        case 1: case 2: case 3: case 4: case 5: case 6: case 7: case 8: case 9: case 10:
        case 20: case 25: case 27: case 28: case 29: case 30: case 31: case 32: case 36: case 37:
            break;   // scans/registrations succeed; enumeration returns zero entries and lookups return false
        default: result = RES_FAIL; break;   // cannot connect, pair or configure a device that is absent
        }
    }
    if (first || trace) LOG("sf: %s%s object %u command %u (%u data words in): result %#x, handle %#x, child %u",
                            g_sf[i].name, g_sf[i].served ? "" : " (not served: safe empty answer)", obj, cmd, ndw, result, handle, child);
    // The response: no special header and no descriptors, so the data words start at +8 and the CMIF part at +0x10; everything after the headers up to the buffer's end reads as zero
    size_t end = size < 0x1000 ? size : 0x1000;
    memset(base, 0, end);
    m[1] = (uint32_t)((end - (special ? 16 : 8)) / 4 < 0x3ff ? (end - (special ? 16 : 8)) / 4 : 0x3ff);
    if (special) { m[1] |= 0x80000000u; m[2] = special; m[3] = handle; }
    size_t out = 0x10 + (dom ? 16 : 0);
    uint32_t *o = (uint32_t *)(base + out); o[0] = 0x4f434653; o[1] = ver; o[2] = result; o[3] = 0;   // "SFCO"; a domain's out-object count before it stays 0
    if (child) { *(uint32_t *)(base + 0x10) = 1; o[4] = child; }
    if (acquired) o[4] = 1;
    return RES_OK;
}
