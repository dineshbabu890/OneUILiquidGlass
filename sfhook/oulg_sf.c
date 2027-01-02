// SurfaceFlinger hook: loaded first in surfaceflinger's DT_NEEDED list, so its exported
// glShaderSource / eglGetProcAddress interpose RenderEngine's. Every distinct shader source is
// written once, complete, to DUMP (logcat truncates and prunes). Rounded-rect texture programs are
// rewritten by refract.h: rounded-rect vertex shaders pass the corner radius and position on, and
// the matching fragment shaders refract the module's own cards (tagged by a magic corner radius) at
// the rim. A rewrite the driver does not compile is reverted to the original source on the spot.
// debug.oulg.sf.norewrite=1 (read when a shader is first seen) keeps every source unchanged.
#define _GNU_SOURCE
#include <android/log.h>
#include <dlfcn.h>
#include <fcntl.h>
#include <pthread.h>
#include <stdint.h>
#include <inttypes.h>
#include <stdio.h>
#include <stdlib.h>
#include <math.h>
#include <string.h>
#include <time.h>
#include <unistd.h>
#include <link.h>
#include <sys/mman.h>
#include <sys/system_properties.h>
#include <EGL/egl.h>
#include <GLES2/gl2.h>
#define OULG_NOWBAR_MOTION 1
#include "refract.h"
#include "relocs.h"
#include "health.h"

#include "xfade_diag.h"
#define TAG "OULG_SF"
#define OULG_XFADE_FILE "/data/misc/surfaceflinger/oulg_xfade"
#define DUMP "/data/misc/surfaceflinger/oulg_shaders.txt"
#define MAX_SEEN 8192

typedef void (*ShaderSourceFn)(GLuint, GLsizei, const GLchar *const *, const GLint *);
typedef __eglMustCastToProperFunctionPointerType (*GetProcFn)(const char *);

static ShaderSourceFn real_shader_source;
typedef void (*CompileFn)(GLuint);
typedef void (*GetShaderivFn)(GLuint, GLenum, GLint *);
static CompileFn real_compile;
static GetShaderivFn real_get_shaderiv;
static GetProcFn real_get_proc;
static pthread_mutex_t lock = PTHREAD_MUTEX_INITIALIZER;
static uint64_t seen[MAX_SEEN];
static int seen_count, logged;

void glShaderSource(GLuint shader, GLsizei count, const GLchar *const *strings, const GLint *lengths);
__eglMustCastToProperFunctionPointerType eglGetProcAddress(const char *name);

// The next definition of a symbol. Through DT_NEEDED, RTLD_NEXT finds the GLES/EGL libraries after
// this one; loaded by dlopen its local group holds only libc, liblog and libdl, so the global group
// (surfaceflinger and its own dependencies, which this library is not part of) is searched instead.
static void *resolve(const char *name, void *ours) {
    void *f = dlsym(RTLD_NEXT, name);
    if (!f) f = dlsym(RTLD_DEFAULT, name);
    return f == ours ? NULL : f;
}

// Loaded by dlopen (oulg_inject, route A) this library interposes nothing: its exports are local to
// it. The constructor then points the GOT entries of every loaded object that imports
// glShaderSource or eglGetProcAddress (surfaceflinger's own, where RenderEngine is linked) at this
// library, and keeps the values it replaced as the real functions. Loaded through DT_NEEDED those
// entries already point here and are left alone. RELRO pages are made writable only for the write,
// never executable.
struct got_hook { const char *name; void *ours; void **real; int patched; };
static struct got_hook hooks[8];
static int hook_count = 3;
static int lift_trace;
/**
 * WP2 crossfade diagnostic: the draw hooks are installed when debug.oulg.sf.xfadediag exists when
 * this library loads (any value; absent, nothing more is patched, as without the trace). Its value
 * is then re-read at most every 500 ms from the render thread, so the collector switches it on and
 * off without restarting the compositor.
 */
static int xfade_installed;
static volatile int xfade_on;
static void oulg_uniform1f(GLint location, GLfloat v0);
static void oulg_uniform1fv(GLint location, GLsizei count, const GLfloat *value);
typedef void (*Uniform1fFn)(GLint, GLfloat);
typedef void (*Uniform1fvFn)(GLint, GLsizei, const GLfloat *);
static Uniform1fFn real_uniform1f;
static Uniform1fvFn real_uniform1fv;
static struct xfd_state xfd = { .count = 0, .current = -1 };
static void xfade_linked(GLuint program);
static void xfade_bind(GLuint program);
static void oulg_compile_shader(GLuint shader);
static void oulg_link_program(GLuint program);
static void oulg_attach_shader(GLuint program, GLuint shader);
static void oulg_use_program(GLuint program);
struct oulg_clear;
static unsigned lift_bits(const char *frag, const struct oulg_clear *cl);
static void lift_note_shader(GLuint shader, unsigned bits, const struct oulg_clear *cl);
static void xfade_note_shader(GLuint shader);
typedef void (*AttachFn)(GLuint, GLuint);
typedef void (*UseProgramFn)(GLuint);
typedef void (*LinkProgramFn)(GLuint);
static AttachFn real_attach;
static UseProgramFn real_use_program;
static LinkProgramFn real_link_program;
/** Entries replaced in surfaceflinger's own executable, where DZIF's RenderEngine imports both. */
static int main_patched;
/** Pages whose protection could not be put back after a write (left writable). */
static int prot_failed;

/** PROT_* of the mapping holding addr, from /proc/self/maps, or -1. */
static int page_prot(uintptr_t addr) {
    FILE *f = fopen("/proc/self/maps", "re");
    if (!f) return -1;
    char line[512];
    int prot = -1;
    while (prot < 0 && fgets(line, sizeof line, f)) {
        uintptr_t a, b;
        char perms[5];
        if (sscanf(line, "%" SCNxPTR "-%" SCNxPTR " %4s", &a, &b, perms) != 3 || addr < a || addr >= b) continue;
        prot = (perms[0] == 'r' ? PROT_READ : 0) | (perms[1] == 'w' ? PROT_WRITE : 0) | (perms[2] == 'x' ? PROT_EXEC : 0);
    }
    fclose(f);
    return prot;
}
/**
 * Writes one GOT slot. The page keeps exactly the protection it had: a writable page is written as
 * it is, a read-only one (RELRO) is opened for the write and given its old protection back. An
 * executable page is not touched (it would need execmod), nor one whose protection is unknown.
 */
static int write_slot(void **slot, void *value) {
    long page = sysconf(_SC_PAGESIZE);
    uintptr_t pg = (uintptr_t) slot & ~(uintptr_t) (page - 1);
    int prot = page_prot((uintptr_t) slot);
    if (prot < 0 || (prot & PROT_EXEC)) return 0;
    if (prot & PROT_WRITE) { *slot = value; return 1; }
    if (mprotect((void *) pg, (size_t) page, prot | PROT_WRITE) != 0) return 0;
    void *was = *slot;
    *slot = value;
    if (mprotect((void *) pg, (size_t) page, prot) != 0) {
        // The page cannot be made read-only again: the entry is put back and counts as not hooked.
        // The page stays writable (nothing else can be done from here), which GOT_DONE reports.
        *slot = was;
        prot_failed++;
        __android_log_print(ANDROID_LOG_WARN, TAG, "GOT page %p left writable: restoring protection failed; entry reverted", (void *) pg);
        return 0;
    }
    return 1;
}
struct patch_ctx { struct dl_phdr_info *info; const ElfW(Sym) *symtab; const char *strtab; int is_main; };
static void patch_reloc(uint64_t r_offset, uint64_t r_info, void *arg) {
    struct patch_ctx *c = arg;
    uint32_t type = ELF64_R_TYPE(r_info);
    if (type != R_AARCH64_JUMP_SLOT && type != R_AARCH64_GLOB_DAT && type != R_AARCH64_ABS64) return;
    uint32_t sym = ELF64_R_SYM(r_info);
    if (!sym) return;
    const char *name = c->strtab + c->symtab[sym].st_name;
    for (int h = 0; h < hook_count; h++) {
        if (strcmp(name, hooks[h].name) != 0) continue;
        void **slot = (void **) (c->info->dlpi_addr + r_offset);
        if (*slot == hooks[h].ours) continue;
        void *was = *slot;
        if (!write_slot(slot, hooks[h].ours)) {
            __android_log_print(ANDROID_LOG_WARN, TAG, "GOT %s in %s: not writable (protection %d)", name, c->info->dlpi_name, page_prot((uintptr_t) slot));
            continue;
        }
        if (was && was != hooks[h].ours && !*hooks[h].real) *hooks[h].real = was;
        hooks[h].patched++;
        if (c->is_main) main_patched++;
        __android_log_print(ANDROID_LOG_INFO, TAG, "GOT %s patched in %s (type %u, offset 0x%llx)", name,
                            c->info->dlpi_name && c->info->dlpi_name[0] ? c->info->dlpi_name : "(main)", type, (unsigned long long) r_offset);
    }
}
static int patch_object(struct dl_phdr_info *info, size_t size, void *self) {
    (void) size;
    (void) self;
    if (info->dlpi_name && (strstr(info->dlpi_name, "liboulg_sf") || strstr(info->dlpi_name, "/libEGL") || strstr(info->dlpi_name, "/libGLES")))
        return 0;
    const ElfW(Dyn) *dyn = NULL;
    for (int i = 0; i < info->dlpi_phnum; i++)
        if (info->dlpi_phdr[i].p_type == PT_DYNAMIC) dyn = (const ElfW(Dyn) *) (info->dlpi_addr + info->dlpi_phdr[i].p_vaddr);
    if (!dyn) return 0;
    struct patch_ctx c = { info, NULL, NULL, 0 };
    const ElfW(Rela) *rel[2] = {NULL, NULL};
    size_t relsz[2] = {0, 0}, packedsz = 0;
    const uint8_t *packed = NULL;
    for (; dyn->d_tag != DT_NULL; dyn++) {
        // Bionic leaves the dynamic section unrelocated: pointers are link-time addresses.
        ElfW(Addr) a = dyn->d_un.d_ptr < info->dlpi_addr ? info->dlpi_addr + dyn->d_un.d_ptr : dyn->d_un.d_ptr;
        switch (dyn->d_tag) {
            case DT_SYMTAB: c.symtab = (const ElfW(Sym) *) a; break;
            case DT_STRTAB: c.strtab = (const char *) a; break;
            case DT_JMPREL: rel[0] = (const ElfW(Rela) *) a; break;
            case DT_PLTRELSZ: relsz[0] = dyn->d_un.d_val; break;
            case DT_RELA: rel[1] = (const ElfW(Rela) *) a; break;
            case DT_RELASZ: relsz[1] = dyn->d_un.d_val; break;
            case DT_ANDROID_RELA: packed = (const uint8_t *) a; break;
            case DT_ANDROID_RELASZ: packedsz = dyn->d_un.d_val; break;
        }
    }
    if (!c.symtab || !c.strtab) return 0;
    c.is_main = info->dlpi_name && (info->dlpi_name[0] == 0 || strstr(info->dlpi_name, "/bin/surfaceflinger"));
    oulg_rela_each(rel[0], relsz[0], patch_reloc, &c);
    oulg_rela_each(rel[1], relsz[1], patch_reloc, &c);
    if (packed && oulg_aps2_each(packed, packedsz, patch_reloc, &c) < 0)
        __android_log_print(ANDROID_LOG_WARN, TAG, "GOT packed relocations of %s unreadable", info->dlpi_name);
    return 0;
}

// A process-bound acknowledgement, independent of residual global properties. Failure to
// write is deliberately unknown to the helper, never evidence of success.
static pthread_mutex_t health_lock = PTHREAD_MUTEX_INITIALIZER;
static int health_got, health_rewrite, health_target;
static void publish_health(int rewrite) {
    if (!health_target) return;
    pthread_mutex_lock(&health_lock);
    health_rewrite |= rewrite;
    char tmp[128]; snprintf(tmp, sizeof tmp, "%s.%d.tmp", OULG_HEALTH, getpid());
    FILE *f = fopen(tmp, "w");
    if (f) {
        fprintf(f, "%d %llu %d %d\n", getpid(), oulg_start(getpid()), health_got, health_rewrite);
        if (fclose(f) == 0) rename(tmp, OULG_HEALTH);
    }
    pthread_mutex_unlock(&health_lock);
}
// Build identity (round 8). OULG_LIB_VERSION is live/version.prop's version and OULG_SRC_ID a hash
// of this file and refract.h, both from build.sh: the same sources always give the same binary (an
// APK update alone does not ask for a reinstall), and any change to them gives another id. A build
// without the defines reports "unset". OULG_TRACE_VERSION names the lift trace this binary carries
// (2: SF_LIFT_COMPILED/USE/BIND/BURST; 3: bit 4 marks the shade-refraction programs). Published as the SF_BUILD log line and the oulg_build file
// (pid and start time, as oulg_health); no property, which SELinux may refuse surfaceflinger anyway.
// A binary older than round 8 writes neither, so no oulg_build for the running pid is an old binary
// and traceOn=0 a new one with the trace off.
#ifndef OULG_LIB_VERSION
#define OULG_LIB_VERSION "unset"
#endif
#ifndef OULG_SRC_ID
#define OULG_SRC_ID "unset"
#endif
#define OULG_TRACE_VERSION "3"
#define OULG_BUILD_FILE "/data/misc/surfaceflinger/oulg_build"
#define OULG_STRUCT_FILE "/data/misc/surfaceflinger/oulg_struct"
static void announce_build(void) {
    char id[PROP_VALUE_MAX];
    snprintf(id, sizeof id, "%s/o%s/t%s/%s/%d", OULG_LIB_VERSION, OULG_OPTICS_VERSION, OULG_TRACE_VERSION, OULG_SRC_ID, lift_trace);
    int written = 0;
    char tmp[128]; snprintf(tmp, sizeof tmp, "%s.%d.tmp", OULG_BUILD_FILE, getpid());
    FILE *f = fopen(tmp, "w");
    if (f) {
        fprintf(f, "pid=%d start=%llu version=%s optics=%s trace=%s src=%s traceOn=%d\n", getpid(), oulg_start(getpid()),
                OULG_LIB_VERSION, OULG_OPTICS_VERSION, OULG_TRACE_VERSION, OULG_SRC_ID, lift_trace);
        written = fclose(f) == 0 && rename(tmp, OULG_BUILD_FILE) == 0;
    }
    __android_log_print(ANDROID_LOG_INFO, TAG, "SF_BUILD id=%s version=%s optics=%s trace=%s src=%s traceOn=%d pid=%d file=%d",
                        id, OULG_LIB_VERSION, OULG_OPTICS_VERSION, OULG_TRACE_VERSION, OULG_SRC_ID, lift_trace, getpid(), written);
}
__attribute__((constructor)) static void loaded(void) {
    __android_log_print(ANDROID_LOG_INFO, TAG, "LOADED pid=%d", getpid());
    hooks[0] = (struct got_hook) { "glShaderSource", (void *) glShaderSource, (void **) &real_shader_source, 0 };
    hooks[1] = (struct got_hook) { "eglGetProcAddress", (void *) eglGetProcAddress, (void **) &real_get_proc, 0 };
    hooks[2] = (struct got_hook) { "glCompileShader", (void *) oulg_compile_shader, (void **) &real_compile, 0 };
    char trace[PROP_VALUE_MAX] = "";
    lift_trace = __system_property_get("debug.oulg.trace", trace) > 0 && strcmp(trace, "1") == 0;
    if (lift_trace) {
        hooks[3] = (struct got_hook) { "glAttachShader", (void *) oulg_attach_shader, (void **) &real_attach, 0 };
        hooks[4] = (struct got_hook) { "glUseProgram", (void *) oulg_use_program, (void **) &real_use_program, 0 };
        hooks[5] = (struct got_hook) { "glLinkProgram", (void *) oulg_link_program, (void **) &real_link_program, 0 };
        hook_count = 6;
    }
    char xd[PROP_VALUE_MAX] = "";
    xfade_installed = __system_property_get("debug.oulg.sf.xfadediag", xd) > 0;
    if (xfade_installed) {
        xfade_on = xd[0] == '1';
        hooks[3] = (struct got_hook) { "glAttachShader", (void *) oulg_attach_shader, (void **) &real_attach, 0 };
        hooks[4] = (struct got_hook) { "glUseProgram", (void *) oulg_use_program, (void **) &real_use_program, 0 };
        hooks[5] = (struct got_hook) { "glLinkProgram", (void *) oulg_link_program, (void **) &real_link_program, 0 };
        hooks[6] = (struct got_hook) { "glUniform1f", (void *) oulg_uniform1f, (void **) &real_uniform1f, 0 };
        hooks[7] = (struct got_hook) { "glUniform1fv", (void *) oulg_uniform1fv, (void **) &real_uniform1fv, 0 };
        hook_count = 8;
    }
    // The collector's proof that this PID carries the diagnostic hooks (a stale file names another PID).
    {
        FILE *xf = fopen(OULG_XFADE_FILE, "we");
        if (xf) { fprintf(xf, "installed=%d on=%d pid=%d\n", xfade_installed, (int) xfade_on, getpid()); fclose(xf); }
    }
    dl_iterate_phdr(patch_object, NULL);
    // Objects loaded later are not walked. On DZIF the executable itself imports both functions
    // (dzif-port.md), and it is loaded before the entry point; main=0 means that did not hold.
    if (lift_trace)
        __android_log_print(ANDROID_LOG_INFO, TAG, "SF_LIFT_TRACE on glCompileShader=%d glAttachShader=%d glUseProgram=%d glLinkProgram=%d",
                            hooks[2].patched, hooks[3].patched, hooks[4].patched, hooks[5].patched);
    __android_log_print(main_patched && !prot_failed ? ANDROID_LOG_INFO : ANDROID_LOG_WARN, TAG, "GOT_DONE glShaderSource=%d eglGetProcAddress=%d main=%d protfail=%d",
                        hooks[0].patched, hooks[1].patched, main_patched, prot_failed);
    char exe[256];
    ssize_t exe_len = readlink("/proc/self/exe", exe, sizeof exe - 1);
    if (exe_len > 0) { exe[exe_len] = 0; health_target = !strcmp(exe, "/system/bin/surfaceflinger"); }
    health_got = main_patched > 0 && !prot_failed && hooks[0].patched > 0 && hooks[1].patched > 0;
    // Health contract: never let residual capabilities from a previous SurfaceFlinger PID authorise
    // SystemUI to delegate optics to this PID before this PID compiles a fragment rewrite.
    if (health_target) {
        unlink(OULG_STRUCT_FILE);
        int opt_rst = __system_property_set("debug.oulg.sf.optics", "0");
        int clr_rst = __system_property_set("debug.oulg.sf.clear", "");
        __android_log_print(ANDROID_LOG_INFO, TAG,
            "SF_HEALTH_RESET pid=%d opticsCleared=%d clearCleared=%d",
            getpid(), opt_rst == 0, clr_rst == 0);
    }
    publish_health(0);
    if (health_target) announce_build();
}

static uint64_t fnv1a(const char *s, size_t n) {
    uint64_t h = 1469598103934665603ULL;
    for (size_t i = 0; i < n; i++) { h ^= (unsigned char) s[i]; h *= 1099511628211ULL; }
    return h;
}

static void log_source(GLuint shader, GLsizei count, const GLchar *const *strings, const GLint *lengths) {
    size_t total = 0;
    for (GLsizei i = 0; i < count; i++) total += lengths && lengths[i] >= 0 ? (size_t) lengths[i] : strlen(strings[i]);
    char *buf = malloc(total + 1);
    if (!buf) return;
    size_t at = 0;
    for (GLsizei i = 0; i < count; i++) {
        size_t n = lengths && lengths[i] >= 0 ? (size_t) lengths[i] : strlen(strings[i]);
        memcpy(buf + at, strings[i], n); at += n;
    }
    buf[at] = 0;
    uint64_t h = fnv1a(buf, at);
    pthread_mutex_lock(&lock);
    int fresh = 1;
    for (int i = 0; i < seen_count; i++) if (seen[i] == h) { fresh = 0; break; }
    if (fresh && seen_count < MAX_SEEN) seen[seen_count++] = h;
    int index = fresh ? ++logged : 0;
    pthread_mutex_unlock(&lock);
    if (fresh) {
        char head[160];
        int n = snprintf(head, sizeof head, "\n===== SRC n=%d hash=%016llx shader=%u len=%zu =====\n",
                         index, (unsigned long long) h, shader, at);
        int fd = open(DUMP, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0644);
        if (fd >= 0) {
            write(fd, head, (size_t) n);
            write(fd, buf, at);
            close(fd);
        }
        __android_log_print(ANDROID_LOG_INFO, TAG, "SRC n=%d hash=%016llx len=%zu file=%s",
                            index, (unsigned long long) h, at, fd >= 0 ? "ok" : "failed");
    }
    free(buf);
}

static int rewrite_disabled(void) {
    char v[PROP_VALUE_MAX] = {0};
    return __system_property_get("debug.oulg.sf.norewrite", v) > 0 && v[0] == '1';
}

static void dump_text(const char *tag, GLuint shader, const char *text) {
    int fd = open(DUMP, O_WRONLY | O_CREAT | O_APPEND | O_CLOEXEC, 0644);
    if (fd < 0) return;
    char head[96];
    int n = snprintf(head, sizeof head, "\n===== %s shader=%u =====\n", tag, shader);
    write(fd, head, (size_t) n);
    write(fd, text, strlen(text));
    close(fd);
}

// Deduplicate shader compilation (HANDOFF 9.5): compiles() already validates the rewritten source
// inside glShaderSource; Skia immediately calls glCompileShader on the same shader object. Skipping
// the redundant second compile (kill-switch debug.oulg.sf.dedupcompile=0) cuts ~50% of compile stall.
#define PRECOMP_MAX 128
struct precomp_entry { GLuint shader; int ok; uint64_t hash; double verify_ms; };
static struct precomp_entry precomp[PRECOMP_MAX];
static pthread_mutex_t precomp_lock = PTHREAD_MUTEX_INITIALIZER;

static double mono_ms_f(void) {
    struct timespec ts; clock_gettime(CLOCK_MONOTONIC, &ts);
    return (double) ts.tv_sec * 1000.0 + (double) ts.tv_nsec / 1e6;
}

static int dedup_compile_on(void) {
    char v[PROP_VALUE_MAX] = {0};
    return !(__system_property_get("debug.oulg.sf.dedupcompile", v) > 0 && v[0] == '0');
}

static void precomp_set(GLuint shader, int ok, uint64_t hash, double verify_ms) {
    pthread_mutex_lock(&precomp_lock);
    int slot = -1;
    for (int i = 0; i < PRECOMP_MAX; i++) {
        if (precomp[i].shader == shader) { slot = i; break; }
        if (slot < 0 && precomp[i].shader == 0) slot = i;
    }
    if (slot < 0) slot = (int) (shader % PRECOMP_MAX);
    precomp[slot] = (struct precomp_entry) { shader, ok, hash, verify_ms };
    pthread_mutex_unlock(&precomp_lock);
}

static int precomp_take(GLuint shader, uint64_t *hash_out, double *verify_ms_out) {
    int ok = 0;
    pthread_mutex_lock(&precomp_lock);
    for (int i = 0; i < PRECOMP_MAX; i++) {
        if (precomp[i].shader != shader) continue;
        ok = precomp[i].ok;
        if (hash_out) *hash_out = precomp[i].hash;
        if (verify_ms_out) *verify_ms_out = precomp[i].verify_ms;
        precomp[i].ok = 0;
        break;
    }
    pthread_mutex_unlock(&precomp_lock);
    return ok;
}

// Compiles text into shader now and reports whether the driver accepted it.
static int compiles(GLuint shader, const char *text, uint64_t hash) {
    const GLchar *one[1] = {text};
    real_shader_source(shader, 1, one, NULL);
    double t0 = mono_ms_f();
    GLint ok = 0;
    real_compile(shader);
    real_get_shaderiv(shader, GL_COMPILE_STATUS, &ok);
    double dt = mono_ms_f() - t0;
    precomp_set(shader, ok ? 1 : 0, hash, dt);
    return ok;
}

static void oulg_compile_shader(GLuint shader) {
    if (!real_compile) real_compile = (CompileFn) resolve("glCompileShader", (void *) oulg_compile_shader);
    if (!real_compile || real_compile == oulg_compile_shader) return;
    uint64_t hash = 0;
    double verify_ms = 0.0;
    int precompiled = precomp_take(shader, &hash, &verify_ms);
    if (precompiled && dedup_compile_on()) {
        if (lift_trace)
            __android_log_print(ANDROID_LOG_INFO, TAG,
                "SF_COMPILE_COST shader=%u hash=%016llx verifyMs=%.2f compileMs=0.00 skipped=1",
                shader, (unsigned long long) hash, verify_ms);
        return;
    }
    double t0 = lift_trace ? mono_ms_f() : 0.0;
    real_compile(shader);
    if (lift_trace && hash != 0) {
        double dt = mono_ms_f() - t0;
        __android_log_print(ANDROID_LOG_INFO, TAG,
            "SF_COMPILE_COST shader=%u hash=%016llx verifyMs=%.2f compileMs=%.2f skipped=0",
            shader, (unsigned long long) hash, verify_ms, dt);
    }
}

static void oulg_link_program(GLuint program) {
    if (!real_link_program) real_link_program = (LinkProgramFn) resolve("glLinkProgram", (void *) oulg_link_program);
    if (!real_link_program || real_link_program == oulg_link_program) return;
    double t0 = lift_trace ? mono_ms_f() : 0.0;
    real_link_program(program);
    if (xfade_installed) xfade_linked(program);
    if (lift_trace) {
        double dt = mono_ms_f() - t0;
        if (dt >= 4.0)
            __android_log_print(ANDROID_LOG_INFO, TAG, "SF_LINK_COST program=%u linkMs=%.2f", program, dt);
    }
}

// Fragment rewrites read outputs that only rewritten vertex shaders declare. Skia compiles a
// program's fragment shader before its vertex shader, so a vertex shader that cannot carry them
// (neither the full nor the zero-output version compiles) stops further fragment rewrites; the one
// program already paired with it fails to link and Skia retries it unrewritten.
static int vertex_broken;

// Shader diagnostics, read at compile time (requires a SurfaceFlinger restart/cache refresh):
// 1 is the established magenta/cyan tag proof; 2 paints the raw backdrop luminance sampled at the
// KG outline in green, before material, opacity and glow composition; 3 and 4 replace every tagged
// card by its field map (shift, blur radius; refract.h), for host tests. 0 is the production path.
// The lens strength travels in the tag, set live by the module.
static int debug_tint(void) {
    char v[PROP_VALUE_MAX] = {0};
    if (__system_property_get("debug.oulg.sf.debug", v) <= 0) return 0;
    return v[1] || v[0] < '1' || v[0] > '5' ? 0 : v[0] - '0';
}

static float prop_float(const char *name, float fallback) {
    char v[PROP_VALUE_MAX] = {0};
    if (__system_property_get(name, v) <= 0) return fallback;
    char *end = NULL;
    float f = strtof(v, &end);
    return end != v && *end == '\0' && isfinite(f) ? f : fallback;
}

// Optical profiles, read when a shader is compiled like the debug tint. Profile 0 (heads-up; the
// established material): debug.oulg.sf.core (body blur radius in px, 0 = off), debug.oulg.sf.taps
// (taps per pixel) and debug.oulg.sf.ramp (depth where the body radius is reached, in bevels)
// and debug.oulg.sf.hubloom (bloom control of the body disc; 0 restores the plain disc) and
// debug.oulg.sf.edgeblur (blur radius at the outline in px, one curve to the core; 0 restores v0.7).
// Profile 1 (lockscreen): debug.oulg.sf.kgcore, .kgtaps, .kgramp, .kgsat (body saturation),
// .kgtone (highlight knee), .kgrim (rim reflectance gain), .kgspec (specular strength), .kgflat and
// .kglevel (transmission flattening toward a luma level), .kgcool (cool tint), .kgtilt (rim tilt at
// the outline, rad), .kgline (contour strength) and .kgcorecap (body blur radius cap in px; 80 or
// more restores v0.11) and .kgflatcap (flattening weight cap; 1 restores v0.11) and .kgcoredim (core gain; 0
// restores v0.11) and .kgglow (rim glow width; 1 with kgrim 1 and kgspec 0.30 restores v0.11). Profile 2
// (expanded-shade legibility): debug.oulg.sf.shadecap and .shadelift (luma limits). Profile 3
// (Quick Settings edge light): debug.oulg.sf.qslens (refraction strength; 0 = none), .qsbody (opacity
// of the refracted backdrop at the outline) and .qsdepth (penetration depth in px of light from a
// white edge), the rest OULG_QS_* in refract.h. The edge
// light of profiles 0-2: debug.oulg.sf.hulight, .kglight and .shadelight (gain; 0 restores v0.26
// exactly). KG additionally controls only the faint inward light veil's maximum reach with
// .kgdepth (px), leaving the bright, local backdrop-reactive rim independent; .kgdiffuse is that
// veil's opacity as a share of the entering light (0.18 = approved). Edge diffusion of profiles 0 and 2 (0 = none): .hudiffuse/.hudiffreach
// and .shadediffuse/.shadediffreach (opacity at the outline times sqrt of the edge backdrop's
// luma above the floor, optics 23; reach in px, heads-up default 48). Which
// profile a card gets travels in its tag, set live by the module.
// .kggradient (0..1, default 1) enables the continuous glass/body transition;
// .kggradient=0 with .kgcorecap=62 restores the v0.21 lockscreen reference.
// .kgband (transition width / corner radius, default 0.85; 0 restores v0.22), .kgbodylens (body dome,
// uniform magnification excess, default 0.05) and .kgblurexp (blur curve over the transition, default 2)
// drive the v0.23 continuous refraction/blur field.
static void layered_blur(struct oulg_profile p[OULG_PROFILES]) {
    p[0] = OULG_PROFILES_DEFAULT[0];
    p[0].core = prop_float("debug.oulg.sf.core", OULG_CORE_DEFAULT);
    p[0].taps = (int) prop_float("debug.oulg.sf.taps", OULG_HU_TAPS_DEFAULT);
    p[0].ramp = prop_float("debug.oulg.sf.ramp", OULG_HU_RAMP_DEFAULT);
    p[0].bloom = prop_float("debug.oulg.sf.hubloom", OULG_HU_BLOOM_DEFAULT);
    p[0].edge = prop_float("debug.oulg.sf.edgeblur", OULG_HU_EDGE_DEFAULT);
    p[0].lensbody = prop_float("debug.oulg.sf.hubodylens", OULG_HU_BODYLENS_DEFAULT);
    p[0].blur = prop_float("debug.oulg.sf.hublur", OULG_GLOBAL_BLUR_DEFAULT);
    p[0].refract = prop_float("debug.oulg.sf.hurefract", OULG_GLOBAL_REFRACT_DEFAULT);
    p[0].light = prop_float("debug.oulg.sf.hulight", OULG_HU_LIGHT_DEFAULT);
    p[0].diffuse = prop_float("debug.oulg.sf.hudiffuse", OULG_HU_DIFFUSE_DEFAULT);
    p[0].dreach = prop_float("debug.oulg.sf.hudiffreach", OULG_HU_DREACH_DEFAULT);
    // Every field first: those without a property (the edge light's depth, floor and cap) must not be
    // left to the stack.
    p[1] = OULG_PROFILES_DEFAULT[1];
    p[1].core = prop_float("debug.oulg.sf.kgcore", OULG_KG_CORE_DEFAULT);
    p[1].taps = (int) prop_float("debug.oulg.sf.kgtaps", OULG_KG_TAPS_DEFAULT);
    p[1].ramp = prop_float("debug.oulg.sf.kgramp", OULG_KG_RAMP_DEFAULT);
    p[1].sat = prop_float("debug.oulg.sf.kgsat", OULG_KG_SAT_DEFAULT);
    p[1].tone = prop_float("debug.oulg.sf.kgtone", OULG_KG_TONE_DEFAULT);
    p[1].rim = prop_float("debug.oulg.sf.kgrim", OULG_KG_RIM_DEFAULT);
    p[1].spec = prop_float("debug.oulg.sf.kgspec", OULG_KG_SPEC_DEFAULT);
    p[1].flat = prop_float("debug.oulg.sf.kgflat", OULG_KG_FLAT_DEFAULT);
    p[1].level = prop_float("debug.oulg.sf.kglevel", OULG_KG_LEVEL_DEFAULT);
    p[1].cool = prop_float("debug.oulg.sf.kgcool", OULG_KG_COOL_DEFAULT);
    p[1].tilt = prop_float("debug.oulg.sf.kgtilt", OULG_KG_TILT_DEFAULT);
    p[1].line = prop_float("debug.oulg.sf.kgline", OULG_KG_LINE_DEFAULT);
    p[1].ccap = prop_float("debug.oulg.sf.kgcorecap", OULG_KG_CCAP_DEFAULT);
    p[1].fcap = prop_float("debug.oulg.sf.kgflatcap", OULG_KG_FCAP_DEFAULT);
    p[1].cdim = prop_float("debug.oulg.sf.kgcoredim", OULG_KG_CDIM_DEFAULT);
    p[1].glow = prop_float("debug.oulg.sf.kgglow", OULG_KG_GLOW_DEFAULT);
    p[1].gradient = prop_float("debug.oulg.sf.kggradient", OULG_KG_GRADIENT_DEFAULT);
    p[1].band = prop_float("debug.oulg.sf.kgband", OULG_KG_BAND_DEFAULT);
    p[1].lensbody = prop_float("debug.oulg.sf.kgbodylens", OULG_KG_LENSBODY_DEFAULT);
    p[1].blurexp = prop_float("debug.oulg.sf.kgblurexp", OULG_KG_BLUREXP_DEFAULT);
    p[1].edge = prop_float("debug.oulg.sf.kgedgeblur", OULG_KG_EDGE_DEFAULT);
    p[1].blur = prop_float("debug.oulg.sf.kgblur", OULG_GLOBAL_BLUR_DEFAULT);
    p[1].refract = prop_float("debug.oulg.sf.kgrefract", OULG_GLOBAL_REFRACT_DEFAULT);
    p[1].light = prop_float("debug.oulg.sf.kglight", OULG_KG_LIGHT_DEFAULT);
    p[1].lwidth = prop_float("debug.oulg.sf.kgdepth", OULG_KG_LDEPTH_DEFAULT);
    p[1].diffuse = prop_float("debug.oulg.sf.kgdiffuse", OULG_KG_DIFFUSE_DEFAULT);
    // The Fresnel/contour/specular are also the lens's depth cues. Removing all three on device
    // flattened the keyguard card; preserve them by default, with 0 as an isolated A/B probe.
    oulg_kg_fixed_rim(&p[1], prop_float("debug.oulg.sf.kgfixedrim", 1.0f));
    p[2] = OULG_PROFILES_DEFAULT[2];
    p[2].cap = prop_float("debug.oulg.sf.shadecap", OULG_SHADE_CAP_DEFAULT);
    p[2].lift = prop_float("debug.oulg.sf.shadelift", OULG_SHADE_LIFT_DEFAULT);
    p[2].light = prop_float("debug.oulg.sf.shadelight", OULG_SHADE_LIGHT_DEFAULT);
    p[2].diffuse = prop_float("debug.oulg.sf.shadediffuse", OULG_EDGE_DIFFUSE_DEFAULT);
    p[2].dreach = prop_float("debug.oulg.sf.shadediffreach", OULG_EDGE_DREACH_DEFAULT);
    p[3] = OULG_PROFILES_DEFAULT[3];
    p[3].lens = prop_float("debug.oulg.sf.qslens", OULG_QS_LENS_DEFAULT);
    p[3].lwidth = prop_float("debug.oulg.sf.qsdepth", OULG_QS_LWIDTH_DEFAULT);
    p[3].body = prop_float("debug.oulg.sf.qsbody", OULG_QS_BODY_DEFAULT);
    p[3].light = prop_float("debug.oulg.sf.qslight", OULG_QS_LIGHT_DEFAULT);
}

// Clear Glass (refract.h), read when a fragment shader is compiled like the profiles above:
// debug.oulg.sf.huclear and .kgclear select it per profile (0 off: the optics-11 GLSL byte for byte;
// 1 every card of the profile; 2 per card, by the tag's strength slice), and the sf.hc* (heads-up) /
// sf.kc* (lockscreen) properties its parameters: band amp body body2 edge core blurexp, plus for the
// lockscreen veil level dim knee sat cool, and for the heads-up fold (meniscus, 0 = slab) sat scrim
// scrimmax neutral (its clear material), adapt and kernel (its adaptive body: 0 the optics-12 discs,
// 1-3 the nested Gaussian, refract.h); fold (meniscus) and lift for both. Every one of them needs a shader recompilation (in
// practice a SurfaceFlinger restart); only the mode-2 tag slice changes live.
// Names are spelled out (no prefix concatenation) so the registry contract test sees each reader.
static void clear_params(struct oulg_clear *c) {
    *c = OULG_CLEAR_DEFAULT;
    c->mode[0] = (int) prop_float("debug.oulg.sf.huclear", 0.0f);
    c->mode[1] = (int) prop_float("debug.oulg.sf.kgclear", 0.0f);
    c->band[0] = prop_float("debug.oulg.sf.hcband", c->band[0]);
    c->amp[0] = prop_float("debug.oulg.sf.hcamp", c->amp[0]);
    c->body[0] = prop_float("debug.oulg.sf.hcbody", c->body[0]);
    c->body2[0] = prop_float("debug.oulg.sf.hcbody2", c->body2[0]);
    c->edge[0] = prop_float("debug.oulg.sf.hcedge", c->edge[0]);
    c->core[0] = prop_float("debug.oulg.sf.hccore", c->core[0]);
    c->blurexp[0] = prop_float("debug.oulg.sf.hcblurexp", c->blurexp[0]);
    c->band[1] = prop_float("debug.oulg.sf.kcband", c->band[1]);
    c->amp[1] = prop_float("debug.oulg.sf.kcamp", c->amp[1]);
    c->body[1] = prop_float("debug.oulg.sf.kcbody", c->body[1]);
    c->body2[1] = prop_float("debug.oulg.sf.kcbody2", c->body2[1]);
    c->edge[1] = prop_float("debug.oulg.sf.kcedge", c->edge[1]);
    c->core[1] = prop_float("debug.oulg.sf.kccore", c->core[1]);
    c->blurexp[1] = prop_float("debug.oulg.sf.kcblurexp", c->blurexp[1]);
    c->veil = prop_float("debug.oulg.sf.kcveil", c->veil);
    c->level = prop_float("debug.oulg.sf.kclevel", c->level);
    c->dim = prop_float("debug.oulg.sf.kcdim", c->dim);
    c->knee = prop_float("debug.oulg.sf.kcknee", c->knee);
    c->sat = prop_float("debug.oulg.sf.kcsat", c->sat);
    c->cool = prop_float("debug.oulg.sf.kccool", c->cool);
    c->fold[0] = prop_float("debug.oulg.sf.hcfold", c->fold[0]);
    c->fold[1] = prop_float("debug.oulg.sf.kcfold", c->fold[1]);
    c->lift[0] = prop_float("debug.oulg.sf.hclift", c->lift[0]);
    c->lift[1] = prop_float("debug.oulg.sf.kclift", c->lift[1]);
    c->neutral = prop_float("debug.oulg.sf.hcneutral", c->neutral);
    c->hlneutral = prop_float("debug.oulg.sf.hchlneutral", c->hlneutral);
    c->hsat = prop_float("debug.oulg.sf.hcsat", c->hsat);
    c->scrim = prop_float("debug.oulg.sf.hcscrim", c->scrim);
    c->scrimmax = prop_float("debug.oulg.sf.hcscrimmax", c->scrimmax);
    c->adapt = prop_float("debug.oulg.sf.hcadapt", c->adapt);
    c->kernel = (int) prop_float("debug.oulg.sf.hckernel", (float) c->kernel);
    // Unlocked-shade refraction (optics 26, refract.h): .shaderefract 1 makes profile 2 the
    // refractive shade material; .srband .sramp .srbody (field), .sredge .srcore (extra blur, px),
    // .srdim (body gain 1 - dim) and .srlight (compositor edge light, 0 = the module's light only).
    c->smode = (int) prop_float("debug.oulg.sf.shaderefract", 0.0f);
    c->sband = prop_float("debug.oulg.sf.srband", c->sband);
    c->samp = prop_float("debug.oulg.sf.sramp", c->samp);
    c->sbody = prop_float("debug.oulg.sf.srbody", c->sbody);
    c->sedge = prop_float("debug.oulg.sf.sredge", c->sedge);
    c->score = prop_float("debug.oulg.sf.srcore", c->score);
    c->sdim = prop_float("debug.oulg.sf.srdim", c->sdim);
    c->slight = prop_float("debug.oulg.sf.srlight", c->slight);
    // Optics 28: .srfilter 0 (default) samples RenderEngine's blurred region texture once at the
    // refracted coordinate; 1 restores optics 27's B-spline + 32-tap disc. Read at compile: restart.
    c->sfilter = (int) prop_float("debug.oulg.sf.srfilter", 0.0f);
    // Optics 29: .srlong (long-edge gain, 1 = optics 28's field) and .srrim (edge light from the read
    // colour, native path; 0 = none). Read at compile: restart.
    c->slong = prop_float("debug.oulg.sf.srlong", c->slong);
    c->srim = prop_float("debug.oulg.sf.srrim", c->srim);
    c->disp[0] = prop_float("debug.oulg.sf.hcdisp", c->disp[0]);
    c->disp[1] = prop_float("debug.oulg.sf.kcdisp", c->disp[1]);
    c->srdisp = prop_float("debug.oulg.sf.srdisp", c->srdisp);
    c->srglint = prop_float("debug.oulg.sf.srglint", c->srglint);
    c->srlip = prop_float("debug.oulg.sf.srlip", c->srlip);
    c->srgleam = prop_float("debug.oulg.sf.srgleam", c->srgleam);
    c->srclear = (int) prop_float("debug.oulg.sf.srclear", 0.0f);
    c->qsclear = (int) prop_float("debug.oulg.sf.qsclear", 0.0f);
    c->kcpool = prop_float("debug.oulg.sf.kcpool", c->kcpool);
    c->srpool = prop_float("debug.oulg.sf.srpool", c->srpool);
    c->kctint = prop_float("debug.oulg.sf.kctint", c->kctint);
    c->kchair = prop_float("debug.oulg.sf.kchair", c->kchair);
    c->kcwrap = prop_float("debug.oulg.sf.kcwrap", c->kcwrap);
    // PR 233 final round: .srdiag 1 compiles the shade diagnostic in (refract.h OULG_SHADE_DIAG); 0
    // (default) leaves it out of every program, so no tag can select it. Read at compile: restart.
    c->sdiag = (int) prop_float("debug.oulg.sf.srdiag", 0.0f);
    char qs_isolation[PROP_VALUE_MAX];
    c->qsproof = __system_property_get("debug.oulg.qslayers", qs_isolation) > 0
            && strcmp(qs_isolation, "container@1312x1372:128") == 0;
    // PR 235 R5 (struct.h): .srstruct (structure suppression strength, 0 = nothing emitted), .srstructreach
    // (px), .srstructlo (relative-contrast threshold), .srstructtaps (4, 6, 8, 12) and .srstructdiag
    // (1 compiles the weight diagnostic in). Read at compile: restart.
    c->sstruct = prop_float("debug.oulg.sf.srstruct", 0.0f);
    c->sreach = prop_float("debug.oulg.sf.srstructreach", c->sreach);
    c->slo = prop_float("debug.oulg.sf.srstructlo", c->slo);
    c->staps = (int) prop_float("debug.oulg.sf.srstructtaps", (float) c->staps);
    c->stdiag = (int) prop_float("debug.oulg.sf.srstructdiag", 0.0f);
    // Optics 30: WP3 regional tonal operator (default on with native shade refract; 0 restores optics 29),
    // QS structural suppression equivalence (default on with srstruct > 0; 0 restores optics 29),
    // and WP2 profile-3 crossfade emulation (default 0 until SF_XFADE k= is confirmed).
    c->srtonemap = (int) prop_float("debug.oulg.sf.srtonemap", (c->smode == 1 && c->sfilter == 0) ? 1.0f : 0.0f);
    c->qsst = (int) prop_float("debug.oulg.sf.qsstruct", c->sstruct > 0.0f ? 1.0f : 0.0f);
    char xf_mode[PROP_VALUE_MAX];
    if (!c->qsproof && __system_property_get("debug.oulg.sf.qsxfade", xf_mode) > 0
            && !strcmp(xf_mode, "grid6")) {
        c->qsproof = 2;
        c->qsxfade = 0.0f; // never enable the all-profile override in this arm
    } else {
        c->qsxfade = prop_float("debug.oulg.sf.qsxfade", 0.0f);
    }
    // InstallerX dialog lens (refract.h OULG_FS_IX_*): .ix 1 compiles the r x.75 carrier in (0, default:
    // nothing emitted); .ixlens (dome), .ixband (band / r), .ixamp (bevel slab), .ixdisp (chromatic
    // split), .ixlift, .ixsat, .ixlight and .ixlwidth (edge light). Read at compile: restart.
    c->ixmode = (int) prop_float("debug.oulg.sf.ix", 0.0f);
    c->ixlens = prop_float("debug.oulg.sf.ixlens", c->ixlens);
    c->ixband = prop_float("debug.oulg.sf.ixband", c->ixband);
    c->ixamp = prop_float("debug.oulg.sf.ixamp", c->ixamp);
    c->ixdisp = prop_float("debug.oulg.sf.ixdisp", c->ixdisp);
    c->ixlift = prop_float("debug.oulg.sf.ixlift", c->ixlift);
    c->ixsat = prop_float("debug.oulg.sf.ixsat", c->ixsat);
    c->ixlight = prop_float("debug.oulg.sf.ixlight", c->ixlight);
    c->ixlwidth = prop_float("debug.oulg.sf.ixlwidth", c->ixlwidth);
    // Its rim and body (lock screen model, own strengths): .ixbody, .ixrim, .ixline, .ixprism, .ixspec, .ixveil.
    c->ixbody = prop_float("debug.oulg.sf.ixbody", c->ixbody);
    c->ixrim = prop_float("debug.oulg.sf.ixrim", c->ixrim);
    c->ixline = prop_float("debug.oulg.sf.ixline", c->ixline);
    c->ixprism = prop_float("debug.oulg.sf.ixprism", c->ixprism);
    c->ixspec = prop_float("debug.oulg.sf.ixspec", c->ixspec);
    c->ixveil = prop_float("debug.oulg.sf.ixveil", c->ixveil);
    // The InstallerX dim (ix.dim), mirrored by the app: undone inside the dialog's lens.
    c->ixundim = prop_float("debug.oulg.sf.ixundim", c->ixundim);
    // Edge absorption over light backdrops, and corner samples kept off the outer blur's squares.
    c->ixabsorb = prop_float("debug.oulg.sf.ixabsorb", c->ixabsorb);
    oulg_fix_clear(c);
}

// What was last compiled, published once per change: debug.oulg.sf.clear = "hu:<mode>,kg:<mode>"
// and one CLEAR_OPTICS log line with the effective (range-checked) parameters. SELinux may refuse
// surfaceflinger the property write, as for debug.oulg.sf.optics; the log line still records it.
// A mode here is what a fragment program was compiled with, not proof that a card was drawn clear.
static pthread_mutex_t clear_lock = PTHREAD_MUTEX_INITIALIZER;
static struct oulg_clear clear_published;
static int clear_published_any;
static void announce_clear(const struct oulg_clear *c, const struct oulg_profile p[OULG_PROFILES]) {
    pthread_mutex_lock(&clear_lock);
    int changed = !clear_published_any || memcmp(&clear_published, c, sizeof *c) != 0;
    if (changed) { clear_published = *c; clear_published_any = 1; }
    pthread_mutex_unlock(&clear_lock);
    if (!changed) return;
    // Round 8: the lifts each family was compiled with (0 when the family emits none), the optics
    // and trace versions. A binary before round 8 publishes only "hu:<m>,kg:<m>".
    double hl = oulg_hu_material_on(c) && c->lift[0] > 0.0f ? (double) c->lift[0] : 0.0;
    double kl = oulg_clear_on(c, 1) && c->lift[1] > 0.0f ? (double) c->lift[1] : 0.0;
    char state[PROP_VALUE_MAX];
    // Optics 26 appends sr:<mode>, the unlocked-shade refraction this program family was compiled with;
    // the module tags shade cards for it only after reading sr:1 here.
    // Optics 28 appends rf:<filter> (0 native, 1 disc); the module picks the card's region radius from it.
    // Optics 29 appends rm:<0|1>, whether the shade rim is drawn; the module then hands it its diffusion.
    snprintf(state, sizeof state, "hu:%d,kg:%d,hl:%.3f,kl:%.3f,o:%s,t:%s,sr:%d,rf:%d,rm:%d", c->mode[0], c->mode[1], hl, kl,
             OULG_OPTICS_VERSION, OULG_TRACE_VERSION, c->smode, c->sfilter, oulg_shade_rim(c));
    // PR 235 R5: st:1 only when the structure operator is compiled (absent otherwise, so the string is
    // unchanged); the module tags the shade panel for it only after reading st:1 here.
    if (oulg_struct_on(c)) {
        size_t used = strlen(state);
        snprintf(state + used, sizeof state - used, ",st:1");
    }
    if (oulg_qs_struct_on(c)) {
        size_t used = strlen(state);
        snprintf(state + used, sizeof state - used, ",qsst:1");
    }
    if (oulg_tonemap_on(c)) {
        size_t used = strlen(state);
        snprintf(state + used, sizeof state - used, ",tm:%d", OULG_TONEMAP_PROTOCOL);
    }
    // ix:1 only when the dialog carrier is compiled; the module tags the dialog with it only then.
    if (oulg_ix_on(c)) {
        size_t used = strlen(state);
        snprintf(state + used, sizeof state - used, ",ix:1");
    }
    int rc = __system_property_set("debug.oulg.sf.clear", state);
    __android_log_print(ANDROID_LOG_INFO, TAG,
        "CLEAR_OPTICS version=%s state=%s hu=%d kg=%d published=%d"
        " hc=band:%.3f,amp:%.4f,body:%.4f,body2:%.4f,edge:%.2f,core:%.2f,blurexp:%.3f,refract:%.3f,blur:%.3f"
        " kc=band:%.3f,amp:%.4f,body:%.4f,body2:%.4f,edge:%.2f,core:%.2f,blurexp:%.3f,refract:%.3f,blur:%.3f"
        " kcmat=veil:%.3f,level:%.3f,dim:%.3f,knee:%.3f,sat:%.3f,cool:%.3f"
        " hcmat=fold:%.3f,cap:%.4f,sat:%.3f,scrim:%.3f,scrimmax:%.3f,adapt:%.3f,lift:%.3f,neutral:%.3f,kernel:%d,hlneutral:%.3f"
        " kcmen=fold:%.3f,cap:%.4f,lift:%.3f"
        " edgeopt=hcdisp:%.3f,kcdisp:%.3f,srdisp:%.3f,srglint:%.3f,srlip:%.3f,srgleam:%.3f,srclear:%d,qsclear:%d,kcpool:%.3f,srpool:%.3f,kctint:%.3f,kchair:%.3f,kcwrap:%.3f",
        OULG_OPTICS_VERSION, state, c->mode[0], c->mode[1], rc == 0,
        (double) c->band[0], oulg_clear_acap(c, 0, p[0].refract), (double) c->body[0], (double) c->body2[0],
        (double) c->edge[0], (double) c->core[0], (double) c->blurexp[0], (double) p[0].refract, (double) p[0].blur,
        (double) c->band[1], oulg_clear_acap(c, 1, p[1].refract), (double) c->body[1], (double) c->body2[1],
        (double) c->edge[1], (double) c->core[1], (double) c->blurexp[1], (double) p[1].refract, (double) p[1].blur,
        (double) c->veil, (double) c->level, (double) c->dim, (double) c->knee, (double) c->sat, (double) c->cool,
        (double) c->fold[0], oulg_meniscus_cap(c, 0, p[0].refract), (double) c->hsat, (double) c->scrim, (double) c->scrimmax, (double) c->adapt,
        (double) c->lift[0], (double) c->neutral, c->kernel, (double) c->hlneutral, (double) c->fold[1], oulg_meniscus_cap(c, 1, p[1].refract), (double) c->lift[1],
        (double) c->disp[0], (double) c->disp[1], (double) c->srdisp, (double) c->srglint, (double) c->srlip, (double) c->srgleam, c->srclear, c->qsclear, (double) c->kcpool, (double) c->srpool,
        (double) c->kctint, (double) c->kchair, (double) c->kcwrap);
    if (oulg_ix_on(c))
        __android_log_print(ANDROID_LOG_INFO, TAG,
            "IX_OPTICS version=%s lens=%.3f band=%.3f amp=%.4f disp=%.3f lift=%.3f sat=%.3f light=%.3f lwidth=%.1f"
            " body=%.3f rim=%.3f line=%.3f prism=%.2f spec=%.3f veil=%.3f undim=%.3f absorb=%.3f published=%d scope=compiled-not-drawn",
            OULG_OPTICS_VERSION, (double) c->ixlens, (double) c->ixband, (double) c->ixamp, (double) c->ixdisp,
            (double) c->ixlift, (double) c->ixsat, (double) c->ixlight, (double) c->ixlwidth,
            (double) c->ixbody, (double) c->ixrim, (double) c->ixline, (double) c->ixprism, (double) c->ixspec,
            (double) c->ixveil, (double) c->ixundim, (double) c->ixabsorb, rc == 0);
    if (oulg_shade_on(c))
        __android_log_print(ANDROID_LOG_INFO, TAG,
            "SHADE_REFRACT_OPTICS version=%s mode=%d band=%.3f amp=%.4f ampEffective=%.4f body=%.4f edge=%.2f core=%.2f"
            " blurexp=2.000 filter=%s taps=%d reads=%d gain=%.4f light=%.3f diffuse=0.000 long=%.3f rim=%.3f diag=%d"
            " published=%d scope=compiled-not-drawn",
            OULG_OPTICS_VERSION, c->smode, (double) c->sband, (double) c->samp, oulg_shade_acap(c), (double) c->sbody,
            (double) c->sedge, (double) c->score, c->sfilter == 0 ? "native" : "disc", c->sfilter == 0 ? 0 : OULG_SHADE_TAPS,
            oulg_shade_reads(c), 1.0 - (double) c->sdim, (double) c->slight, (double) c->slong,
            oulg_shade_rim(c) ? (double) c->srim : 0.0, c->sdiag, rc == 0);
    if (oulg_struct_on(c)) {
        __android_log_print(ANDROID_LOG_INFO, TAG,
            "SHADE_STRUCT_OPTICS version=%s strength=%.3f reach=%.1f lo=%.3f rule=context taps=%d reads=%d pattern=rings3 panelRadius=%.2f diag=%d"
            " scope=compiled-not-drawn",
            OULG_OPTICS_VERSION, (double) c->sstruct, (double) c->sreach, (double) c->slo,
            c->staps, oulg_struct_reads(c), OULG_STRUCT_PANEL_R, c->stdiag);
        // R5c: the same constants in a file (pid and start time, as oulg_build): the R5b archive had no
        // OULG_SF line left in the log buffer by the time the collector ran, so nothing recorded what
        // was compiled. Written once per compile of the shade programs; best effort (SELinux).
        char tmp[128]; snprintf(tmp, sizeof tmp, "%s.%d.tmp", OULG_STRUCT_FILE, getpid());
        FILE *f = fopen(tmp, "w");
        if (f) {
            fprintf(f, "pid=%d start=%llu version=%s optics=%s strength=%.3f reach=%.1f lo=%.3f rule=context taps=%d reads=%d"
                       " pattern=rings3 panelRadius=%.2f diag=%d\n", getpid(), oulg_start(getpid()), OULG_LIB_VERSION,
                    OULG_OPTICS_VERSION, (double) c->sstruct, (double) c->sreach, (double) c->slo,
                    c->staps, oulg_struct_reads(c), OULG_STRUCT_PANEL_R, c->stdiag);
            if (fclose(f) != 0 || rename(tmp, OULG_STRUCT_FILE) != 0) unlink(tmp);
        }
    }
}

// Tells the module that this library's optics are live (debug.oulg.sf.optics = OULG_OPTICS_VERSION)
// once a fragment rewrite compiles; the module only then lets the compositor light profile-1 cards
// instead of its own edge shader. SELinux may refuse surfaceflinger the write; the boot script and a
// manual setprop are the fallbacks.
static int optics_announced;
static unsigned qs_recognized, qs_compiled;
static void announce_optics(void) {
    if (optics_announced) return;
    optics_announced = 1;
    int rc = __system_property_set("debug.oulg.sf.optics", OULG_OPTICS_VERSION);
    __android_log_print(ANDROID_LOG_INFO, TAG, "OPTICS version=%s announced=%d", OULG_OPTICS_VERSION, rc == 0);
}

// Bounded diagnostic: logs why shader rewriting was skipped at most once per reason bit (zero per-frame cost).
static unsigned rewrite_skip_logged;
static void log_rewrite_skipped(unsigned bit, const char *reason, int disabled, int has_compile, int has_getiv) {
    if (rewrite_skip_logged & bit) return;
    rewrite_skip_logged |= bit;
    __android_log_print(ANDROID_LOG_WARN, TAG,
        "REWRITE_SKIPPED reason=%s disabled=%d compile=%d getShaderiv=%d vertexBroken=%d",
        reason, disabled, has_compile, has_getiv, vertex_broken);
}

void glShaderSource(GLuint shader, GLsizei count, const GLchar *const *strings, const GLint *lengths) {
    if (!real_shader_source) real_shader_source = (ShaderSourceFn) resolve("glShaderSource", (void *) glShaderSource);
    if (!real_shader_source || real_shader_source == glShaderSource) return;
    if (!strings || count <= 0) { real_shader_source(shader, count, strings, lengths); return; }
    log_source(shader, count, strings, lengths);
    // Resolve real_compile and real_get_shaderiv independently: GOT patching or eglGetProcAddress
    // may populate real_compile before the first glShaderSource call.
    if (!real_compile) real_compile = (CompileFn) resolve("glCompileShader", (void *) oulg_compile_shader);
    if (real_compile == oulg_compile_shader) real_compile = NULL;
    if (!real_get_shaderiv) real_get_shaderiv = (GetShaderivFn) resolve("glGetShaderiv", NULL);
    int disabled = rewrite_disabled();
    if (disabled) log_rewrite_skipped(1u, "norewrite", disabled, real_compile != NULL, real_get_shaderiv != NULL);
    else if (!real_compile) log_rewrite_skipped(2u, "no_compile", disabled, 0, real_get_shaderiv != NULL);
    else if (!real_get_shaderiv) log_rewrite_skipped(4u, "no_get_shaderiv", disabled, 1, 0);
    char *joined = NULL;
    if (!disabled && real_compile && real_get_shaderiv) {
        size_t total = 0;
        for (GLsizei i = 0; i < count; i++) total += lengths && lengths[i] >= 0 ? (size_t) lengths[i] : strlen(strings[i]);
        joined = malloc(total + 1);
        if (joined) {
            size_t at = 0;
            for (GLsizei i = 0; i < count; i++) {
                size_t n = lengths && lengths[i] >= 0 ? (size_t) lengths[i] : strlen(strings[i]);
                memcpy(joined + at, strings[i], n); at += n;
            }
            joined[at] = 0;
        } else {
            log_rewrite_skipped(8u, "oom", disabled, 1, 1);
        }
    }
    int used = 0;
    precomp_set(shader, 0, 0, 0.0);
    if (joined && strstr(joined, "gl_Position")) {
        struct oulg_clear vclear;
        clear_params(&vclear);
        int tm = oulg_tonemap_on(&vclear);
        char *full = oulg_rewrite_vertex_ix(joined, 1, tm, oulg_ix_on(&vclear));
        if (!full && strstr(joined, "radii_selector") && strstr(joined, "varccoord_S0") && strstr(joined, "vTransformedCoords_")) {
            // A rounded-rect vertex shader this rewrite does not recognise: its fragment shader
            // could expect outputs it lacks.
            vertex_broken = 1;
            __android_log_print(ANDROID_LOG_WARN, TAG, "REWRITE vertex unrecognised; fragment rewrites off");
            dump_text("REWRITE_UNRECOGNISED vertex", shader, joined);
        }
        if (full) {
            uint64_t jhash = fnv1a(joined, strlen(joined));
            int ok = compiles(shader, full, jhash);
            __android_log_print(ANDROID_LOG_INFO, TAG, "REWRITE vertex shader=%u compiled=%d tm=%d", shader, ok, tm);
            dump_text(ok ? "REWRITE_OK vertex" : "REWRITE_FAILED vertex", shader, full);
            free(full);
            used = ok;
            if (!ok) {
                char *zero = oulg_rewrite_vertex_ex(joined, 0, tm);
                used = zero && compiles(shader, zero, jhash);
                free(zero);
                if (!used) { vertex_broken = 1; __android_log_print(ANDROID_LOG_WARN, TAG, "REWRITE vertex unusable; fragment rewrites off"); }
            }
        }
    } else if (joined) {
        int dbg = debug_tint();
        struct oulg_profile profiles[OULG_PROFILES];
        layered_blur(profiles);
        struct oulg_clear clear;
        clear_params(&clear);
        if ((lift_trace || xfade_installed) && oulg_extra_images(joined) > 0 && strstr(joined, "varccoord_S0"))
            xfade_note_shader(shader);
        char *frag = vertex_broken ? NULL : oulg_rewrite_fragment_cl(joined, dbg, profiles, &clear);
        if (!frag) frag = oulg_rewrite_clip_cl(joined, dbg, profiles, &clear);
        if (frag) {
            int ok = compiles(shader, frag, fnv1a(joined, strlen(joined)));
            const char *family = strstr(joined, "uinvRadiiXY") ? "EllipticalRRectClip"
                    : strstr(joined, "uradiusPlusHalf_S") ? "CircularRRectClip" : "FillRRect";
            __android_log_print(ANDROID_LOG_INFO, TAG, "REWRITE fragment shader=%u compiled=%d family=%s",
                                shader, ok, family);
            // A second image read (RenderEngine's small-radius crossfade) passes the unblurred
            // backdrop around the lens. Compile time only, at most 8 lines per process.
            int images = oulg_extra_images(joined);
            if (images > 0) {
                static int extra_logged;
                pthread_mutex_lock(&health_lock);
                int log_it = extra_logged < 8; if (log_it) extra_logged++;
                pthread_mutex_unlock(&health_lock);
                if (log_it) __android_log_print(ANDROID_LOG_WARN, TAG,
                    "REWRITE_EXTRA_IMAGE shader=%u compiled=%d images=%d scope=unrewritten-image-read (crossfade below 10 px?)",
                    shader, ok, images);
            }
            // Composition probe (debug 5): the id each program paints in its odd tiles.
            if (dbg == OULG_DEBUG_PROBE)
                __android_log_print(ANDROID_LOG_INFO, TAG, "PROBE shader=%u id=%04x compiled=%d paint=%d texalpha=%d",
                    shader, oulg_probe_id(joined), ok, strstr(joined, "outputColor_S0.w") != NULL,
                    strstr(joined, "vec4(texture(uTextureSampler_0_S1") == NULL);
            dump_text(ok ? "REWRITE_OK fragment" : "REWRITE_FAILED fragment", shader, frag);
            // Shader-source interception proves capability compilation, not runtime uniforms or draws.
            // Profile 3 is selected by a radius tag at draw time, which this hook cannot observe.
            if (strstr(frag, "oulg_edge")) {
                pthread_mutex_lock(&health_lock);
                qs_recognized++; if (ok) qs_compiled++;
                if (qs_recognized <= 8)
                    __android_log_print(ANDROID_LOG_INFO, TAG,
                        "QS_SF_PROFILE3 sfPid=%d start=%llu got=%d rewrite=%d profileTag=3 scope=shader-capability qsProof=%d recognized=%u compiled=%u drawn=unmeasured light=%.3f",
                        getpid(), oulg_start(getpid()), health_got, ok, clear.qsproof, qs_recognized, qs_compiled, (double)profiles[3].light);
                pthread_mutex_unlock(&health_lock);
            }
            if (ok && lift_trace) lift_note_shader(shader, lift_bits(frag, &clear), &clear);
            free(frag);
            used = ok;
            if (ok) {
                publish_health(1); announce_optics();
                // The profiles as the rewrite range-checked them, for the logged effective amplitude.
                struct oulg_profile fixed[OULG_PROFILES] = {profiles[0], profiles[1], profiles[2], profiles[3]};
                oulg_fix_params(fixed);
                announce_clear(&clear, fixed);
            }
        }
    }
    if (!used) real_shader_source(shader, count, strings, lengths);
    free(joined);
}

// Lift trace (debug.oulg.trace=1 when this library loads; off, nothing below is patched or run).
// glShaderSource proves that a program was compiled with the lift; it cannot show that the program
// ran. With the trace, glAttachShader maps the rewritten fragment shaders that carry a lift onto
// their programs, and glUseProgram logs SF_LIFT_USE when such a program is bound after a quiet
// interval (>= 120 ms), with CLOCK_MONOTONIC milliseconds (SystemClock.uptimeMillis in SystemUI),
// SF_LIFT_BIND for each of the burst's next LIFT_EACH binds, then SF_LIFT_BURST with the bind count
// when the burst ends. Scope: a bind is a draw call of
// that program, not proof that a tagged card was in it; per-profile selection happens on the GPU.
#define LIFT_MAX 64
#define LIFT_EACH 8
static GLuint lift_shader[LIFT_MAX], lift_program[LIFT_MAX];
static unsigned lift_shader_bits[LIFT_MAX], lift_program_bits[LIFT_MAX];
static int lift_shaders, lift_programs;
// WP2 crossfade uniform probe (SF_XFADE k=) and program binary capability probe (SF_PROGBIN).
static GLuint xfade_shader[LIFT_MAX], xfade_program[LIFT_MAX];
static int xfade_logged[LIFT_MAX];
static int xfade_shaders, xfade_programs, progbin_logged;
static pthread_mutex_t lift_lock = PTHREAD_MUTEX_INITIALIZER;
static long long lift_last_ms = -1, lift_burst_start;
static unsigned lift_burst_binds, lift_burst_bits;
static long long mono_ms(void) {
    struct timespec ts; clock_gettime(CLOCK_MONOTONIC, &ts);
    return (long long) ts.tv_sec * 1000LL + ts.tv_nsec / 1000000LL;
}
/**
 * bit 1: the heads-up lift (lift[0]) is compiled in; bit 2: the lockscreen lift (lift[1]); bit 4: the
 * unlocked-shade refraction (optics 27, oulg_shade). A bind of a bit-4 program is RenderEngine choosing
 * a program that can refract a profile-2 draw; which draw decoded profile 2 is decided on the GPU
 * (debug.oulg.shaderefractdiag shows it on screen).
 */
static unsigned lift_bits(const char *frag, const struct oulg_clear *cl) {
    unsigned bits = oulg_shade_on(cl) && strstr(frag, "oulg_shade(s, uv)") ? 4u : 0u;
    if (!strstr(frag, "1.0 - pow(1.0 - clamp(rgb, 0.0, 1.0)")) return bits;
    if (cl->mode[0] != 0 && cl->lift[0] > 0.0f) bits |= 1;
    if (cl->mode[1] != 0 && cl->lift[1] > 0.0f && strstr(frag, "oulg_material_base")) bits |= 2;
    return bits;
}
static void lift_note_shader(GLuint shader, unsigned bits, const struct oulg_clear *cl) {
    if (!lift_trace || !bits) return;
    pthread_mutex_lock(&lift_lock);
    int i = 0;
    while (i < lift_shaders && lift_shader[i] != shader) i++;
    if (i == lift_shaders && lift_shaders < LIFT_MAX) lift_shaders++;
    if (i < LIFT_MAX) { lift_shader[i] = shader; lift_shader_bits[i] = bits; }
    pthread_mutex_unlock(&lift_lock);
    __android_log_print(ANDROID_LOG_INFO, TAG, "SF_LIFT_COMPILED shader=%u bits=%u hl=%.3f kl=%.3f t=%lld",
                        shader, bits, (double) cl->lift[0], (double) cl->lift[1], mono_ms());
}
static void xfade_note_shader(GLuint shader) {
    if (!lift_trace && !xfade_installed) return;
    pthread_mutex_lock(&lift_lock);
    int i = 0;
    while (i < xfade_shaders && xfade_shader[i] != shader) i++;
    if (i == xfade_shaders && xfade_shaders < LIFT_MAX) xfade_shader[xfade_shaders++] = shader;
    pthread_mutex_unlock(&lift_lock);
}
static void oulg_attach_shader(GLuint program, GLuint shader) {
    if (real_attach && real_attach != oulg_attach_shader) real_attach(program, shader);
    pthread_mutex_lock(&lift_lock);
    for (int i = 0; i < lift_shaders; i++) {
        if (lift_shader[i] != shader) continue;
        int j = 0;
        while (j < lift_programs && lift_program[j] != program) j++;
        if (j == lift_programs && lift_programs < LIFT_MAX) lift_programs++;
        if (j < LIFT_MAX) { lift_program[j] = program; lift_program_bits[j] = lift_shader_bits[i]; }
        break;
    }
    for (int i = 0; i < xfade_shaders; i++) {
        if (xfade_shader[i] != shader) continue;
        int j = 0;
        while (j < xfade_programs && xfade_program[j] != program) j++;
        if (j == xfade_programs && xfade_programs < LIFT_MAX) {
            xfade_program[xfade_programs] = program;
            xfade_logged[xfade_programs] = 0;
            xfade_programs++;
        }
        if (xfade_installed) xfd_attach(&xfd, program);
        break;
    }
    pthread_mutex_unlock(&lift_lock);
}
static void probe_xfade_uniforms(GLuint program) {
    typedef void (*GetProgramivFn)(GLuint, GLenum, GLint *);
    typedef void (*GetActiveUniformFn)(GLuint, GLuint, GLsizei, GLsizei *, GLint *, GLenum *, GLchar *);
    typedef GLint (*GetUniformLocationFn)(GLuint, const GLchar *);
    typedef void (*GetUniformfvFn)(GLuint, GLint, GLfloat *);
    GetProgramivFn p_iv = (GetProgramivFn) resolve("glGetProgramiv", NULL);
    GetActiveUniformFn p_au = (GetActiveUniformFn) resolve("glGetActiveUniform", NULL);
    GetUniformLocationFn p_ul = (GetUniformLocationFn) resolve("glGetUniformLocation", NULL);
    GetUniformfvFn p_fv = (GetUniformfvFn) resolve("glGetUniformfv", NULL);
    if (!p_iv || !p_au || !p_ul || !p_fv) return;
    GLint count = 0;
    p_iv(program, GL_ACTIVE_UNIFORMS, &count);
    for (GLint i = 0; i < count && i < 32; i++) {
        char name[64]; GLsizei len = 0; GLint size = 0; GLenum type = 0;
        p_au(program, (GLuint) i, sizeof name, &len, &size, &type, name);
        if (type != GL_FLOAT || size != 1) continue;
        GLint loc = p_ul(program, name);
        if (loc < 0) continue;
        GLfloat val = 0.0f;
        p_fv(program, loc, &val);
        __android_log_print(ANDROID_LOG_INFO, TAG, "SF_XFADE program=%u uniform=%s k=%.4f", program, name, (double) val);
    }
}
static void probe_progbin_once(void) {
    if (progbin_logged) return;
    progbin_logged = 1;
    typedef void (*GetIntegervFn)(GLenum, GLint *);
    GetIntegervFn p_iv = (GetIntegervFn) resolve("glGetIntegerv", NULL);
    if (!p_iv) return;
    GLint nfmt = -1;
    // GL_NUM_PROGRAM_BINARY_FORMATS = 0x87FE (GLES 3.0)
    p_iv(0x87FE, &nfmt);
    __android_log_print(ANDROID_LOG_INFO, TAG, "SF_PROGBIN formats=%d", (int) nfmt);
}
static void oulg_use_program(GLuint program) {
    if (real_use_program && real_use_program != oulg_use_program) real_use_program(program);
    if (xfade_installed) xfade_bind(program);
    if (!lift_trace) return;
    if (!progbin_logged) probe_progbin_once();
    int do_xfade = 0;
    unsigned bits = 0;
    pthread_mutex_lock(&lift_lock);
    for (int j = 0; j < lift_programs; j++) if (lift_program[j] == program) { bits = lift_program_bits[j]; break; }
    for (int j = 0; j < xfade_programs; j++) {
        if (xfade_program[j] == program && !xfade_logged[j]) { xfade_logged[j] = 1; do_xfade = 1; break; }
    }
    long long now = bits ? mono_ms() : 0;
    long long ended_start = 0; unsigned ended_binds = 0, ended_bits = 0; int began = 0;
    if (bits) {
        if (lift_last_ms < 0 || now - lift_last_ms >= 120) {
            if (lift_last_ms >= 0) { ended_start = lift_burst_start; ended_binds = lift_burst_binds; ended_bits = lift_burst_bits; }
            lift_burst_start = now; lift_burst_binds = 0; lift_burst_bits = 0; began = 1;
        }
        lift_burst_binds++; lift_burst_bits |= bits;
        lift_last_ms = now;
    }
    long long last = lift_last_ms;
    unsigned binds_now = lift_burst_binds;
    pthread_mutex_unlock(&lift_lock);
    if (do_xfade) probe_xfade_uniforms(program);
    if (!bits) return;
    if (ended_binds)
        __android_log_print(ANDROID_LOG_INFO, TAG, "SF_LIFT_BURST start=%lld end<=%lld binds=%u bits=%u",
                            ended_start, last, ended_binds, ended_bits);
    if (began)
        __android_log_print(ANDROID_LOG_INFO, TAG, "SF_LIFT_USE program=%u bits=%u t=%lld scope=program-bind", program, bits, now);
    // The first binds of a burst one by one (the wake's first visible frames), then only the count.
    else if (binds_now <= LIFT_EACH)
        __android_log_print(ANDROID_LOG_INFO, TAG, "SF_LIFT_BIND n=%u program=%u bits=%u t=%lld", binds_now, program, bits, now);
}

// WP2 crossfade diagnostic glue (xfade_diag.h): render thread only, like every GL call here.
static long long xfade_poll_ms;
static unsigned xfade_binds;
static void xfade_poll(void) {
    if ((++xfade_binds & 63u) != 1u) return;
    long long now = mono_ms();
    if (now - xfade_poll_ms < 500) return;
    xfade_poll_ms = now;
    char v[PROP_VALUE_MAX] = "";
    __system_property_get("debug.oulg.sf.xfadediag", v);
    int on = v[0] == '1';
    if (on == xfade_on) return;
    xfade_on = on;
    if (!on) xfd.current = -1;
    __android_log_print(ANDROID_LOG_INFO, TAG, "SF_XFADE_DIAG on=%d programs=%d t=%lld scope=uniform-write", on, xfd.count, now);
}
static void xfade_linked(GLuint program) {
    if (xfd_find(&xfd, program) < 0) return;
    typedef void (*GetProgramivFn)(GLuint, GLenum, GLint *);
    typedef void (*GetActiveUniformFn)(GLuint, GLuint, GLsizei, GLsizei *, GLint *, GLenum *, GLchar *);
    typedef GLint (*GetUniformLocationFn)(GLuint, const GLchar *);
    GetProgramivFn p_iv = (GetProgramivFn) resolve("glGetProgramiv", NULL);
    GetActiveUniformFn p_au = (GetActiveUniformFn) resolve("glGetActiveUniform", NULL);
    GetUniformLocationFn p_ul = (GetUniformLocationFn) resolve("glGetUniformLocation", NULL);
    GLint loc = -1, count = 0;
    char name[64] = "";
    if (p_iv && p_au && p_ul) {
        p_iv(program, GL_ACTIVE_UNIFORMS, &count);
        for (GLint i = 0; i < count && i < 32 && loc < 0; i++) {
            GLsizei len = 0; GLint size = 0; GLenum type = 0;
            p_au(program, (GLuint) i, sizeof name, &len, &size, &type, name);
            if (type == GL_FLOAT && size == 1 && xfd_is_mix_name(name)) loc = p_ul(program, name);
        }
    }
    xfd_linked(&xfd, program, loc);
    int i = xfd_find(&xfd, program);
    __android_log_print(ANDROID_LOG_INFO, TAG, "SF_XFADE_LINK program=%u gen=%u loc=%d uniform=%s",
                        program, i >= 0 ? xfd.p[i].gen : 0u, (int) loc, loc >= 0 ? name : "none");
}
static void xfade_bind(GLuint program) {
    xfade_poll();
    if (xfade_on) xfd_bind(&xfd, program);
    else xfd.current = -1;
}
static void xfade_value(GLint location, GLfloat v) {
    long long now = mono_ms();
    int cur = xfd.current;
    if (xfd_uniform(&xfd, location, v, now))
        __android_log_print(ANDROID_LOG_INFO, TAG, "SF_XFADE_DRAW program=%u gen=%u k=%.4f t=%lld",
                            xfd.p[cur].id, xfd.p[cur].gen, (double) v, now);
    if (!xfd_summary_due(&xfd, now)) return;
    for (int i = 0; i < xfd.count; i++) {
        if (!xfd.p[i].draws) continue;
        __android_log_print(ANDROID_LOG_INFO, TAG, "SF_XFADE_SUM program=%u gen=%u draws=%u k=%.4f min=%.4f max=%.4f dropped=%u t=%lld",
                            xfd.p[i].id, xfd.p[i].gen, xfd.p[i].draws, (double) xfd.p[i].k,
                            (double) xfd.p[i].kmin, (double) xfd.p[i].kmax, xfd.dropped, now);
    }
    xfd_summary_reset(&xfd, now);
}
static void oulg_uniform1f(GLint location, GLfloat v0) {
    if (!real_uniform1f) real_uniform1f = (Uniform1fFn) resolve("glUniform1f", (void *) oulg_uniform1f);
    if (real_uniform1f && real_uniform1f != oulg_uniform1f) real_uniform1f(location, v0);
    if (xfd.current >= 0) xfade_value(location, v0);
}
static void oulg_uniform1fv(GLint location, GLsizei count, const GLfloat *value) {
    if (!real_uniform1fv) real_uniform1fv = (Uniform1fvFn) resolve("glUniform1fv", (void *) oulg_uniform1fv);
    if (real_uniform1fv && real_uniform1fv != oulg_uniform1fv) real_uniform1fv(location, count, value);
    if (xfd.current >= 0 && count >= 1 && value) xfade_value(location, value[0]);
}

// Resolves a GL entry point via real_get_proc or dlsym, rejecting self-reference to prevent recursion.
static void *resolve_proc(const char *name, void *ours) {
    void *p = (real_get_proc && real_get_proc != eglGetProcAddress) ? (void *) real_get_proc(name) : NULL;
    if (!p || p == ours) p = resolve(name, ours);
    return p == ours ? NULL : p;
}

// The first names asked of eglGetProcAddress, logged: a renderer that never asks (Vulkan) or that
// asks only for extensions (core GL taken by address) shows here.
static int procs_logged;
__eglMustCastToProperFunctionPointerType eglGetProcAddress(const char *name) {
    if (procs_logged < 24 && name) { procs_logged++; __android_log_print(ANDROID_LOG_INFO, TAG, "PROC %s", name); }
    if (!real_get_proc) real_get_proc = (GetProcFn) resolve("eglGetProcAddress", (void *) eglGetProcAddress);
    if (real_get_proc == eglGetProcAddress) real_get_proc = NULL;
    if (name && strcmp(name, "glShaderSource") == 0) return (__eglMustCastToProperFunctionPointerType) glShaderSource;
    if (name && strcmp(name, "glCompileShader") == 0) {
        if (!real_compile) real_compile = (CompileFn) resolve_proc(name, (void *) oulg_compile_shader);
        return real_compile ? (__eglMustCastToProperFunctionPointerType) oulg_compile_shader : NULL;
    }
    if ((lift_trace || xfade_installed) && name && strcmp(name, "glAttachShader") == 0) {
        if (!real_attach) real_attach = (AttachFn) resolve_proc(name, (void *) oulg_attach_shader);
        return real_attach ? (__eglMustCastToProperFunctionPointerType) oulg_attach_shader : NULL;
    }
    if ((lift_trace || xfade_installed) && name && strcmp(name, "glUseProgram") == 0) {
        if (!real_use_program) real_use_program = (UseProgramFn) resolve_proc(name, (void *) oulg_use_program);
        return real_use_program ? (__eglMustCastToProperFunctionPointerType) oulg_use_program : NULL;
    }
    if ((lift_trace || xfade_installed) && name && strcmp(name, "glLinkProgram") == 0) {
        if (!real_link_program) real_link_program = (LinkProgramFn) resolve_proc(name, (void *) oulg_link_program);
        return real_link_program ? (__eglMustCastToProperFunctionPointerType) oulg_link_program : NULL;
    }
    if (xfade_installed && name && strcmp(name, "glUniform1f") == 0) {
        if (!real_uniform1f) real_uniform1f = (Uniform1fFn) resolve_proc(name, (void *) oulg_uniform1f);
        return real_uniform1f ? (__eglMustCastToProperFunctionPointerType) oulg_uniform1f : NULL;
    }
    if (xfade_installed && name && strcmp(name, "glUniform1fv") == 0) {
        if (!real_uniform1fv) real_uniform1fv = (Uniform1fvFn) resolve_proc(name, (void *) oulg_uniform1fv);
        return real_uniform1fv ? (__eglMustCastToProperFunctionPointerType) oulg_uniform1fv : NULL;
    }
    return real_get_proc ? real_get_proc(name) : NULL;
}
