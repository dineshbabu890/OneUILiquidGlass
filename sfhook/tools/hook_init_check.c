// Integration regression test for sfhook/oulg_sf.c hook initialization and health contract.
// Compiles the real oulg_sf.c against host GL/Android stubs and verifies:
//   1. Exact PR #239 regression: real_compile != NULL && real_get_shaderiv == NULL before the first
//      glShaderSource() still resolves real_get_shaderiv independently, rewrites vertex + fragment
//      shaders, sets health_rewrite=1, publishes sf.optics=30 / sf.clear, and deduplicates
//      glCompileShader() without recursion.
//   2. Self-reference / recursion prevention in resolve_proc() and oulg_compile_shader().
//   3. Stale-PID health reset: residual sf.optics=29 / sf.clear from a prior PID are cleared on
//      load and stay cleared when rewriting cannot run, with REWRITE_SKIPPED logged once (bounded).
#define _GNU_SOURCE
#include <assert.h>
#include <stdarg.h>
#include <stdint.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

// ---- Minimal Android / EGL / GLES2 stubs so oulg_sf.c compiles unmodified on Linux host ----
#define ANDROID_LOG_INFO 4
#define ANDROID_LOG_WARN 5
#define PROP_VALUE_MAX 92

static char last_log_lines[64][256];
static int log_count;
static int skip_log_count;

static int stub_log_print(int prio, const char *tag, const char *fmt, ...) {
    (void) prio; (void) tag;
    char buf[256];
    va_list ap;
    va_start(ap, fmt);
    vsnprintf(buf, sizeof buf, fmt, ap);
    va_end(ap);
    if (log_count < 64) snprintf(last_log_lines[log_count++], 256, "%s", buf);
    if (strstr(buf, "REWRITE_SKIPPED")) skip_log_count++;
    return 0;
}
#define __android_log_print stub_log_print

static char prop_optics[PROP_VALUE_MAX] = "29";
static char prop_clear[PROP_VALUE_MAX] = "hu:1,kg:1,o:29,t:3,sr:1,rf:0,rm:1,st:1";
static char prop_shaderefract[PROP_VALUE_MAX] = "1";
static char prop_srstruct[PROP_VALUE_MAX] = "0.6";

static int stub_prop_get(const char *name, char *out) {
    const char *v = "";
    if (!strcmp(name, "debug.oulg.sf.optics")) v = prop_optics;
    else if (!strcmp(name, "debug.oulg.sf.clear")) v = prop_clear;
    else if (!strcmp(name, "debug.oulg.sf.shaderefract")) v = prop_shaderefract;
    else if (!strcmp(name, "debug.oulg.sf.srstruct")) v = prop_srstruct;
    size_t n = strlen(v);
    if (n >= PROP_VALUE_MAX) n = PROP_VALUE_MAX - 1;
    memcpy(out, v, n);
    out[n] = 0;
    return (int) n;
}
static int stub_prop_set(const char *name, const char *val) {
    if (!strcmp(name, "debug.oulg.sf.optics")) snprintf(prop_optics, sizeof prop_optics, "%s", val ? val : "");
    else if (!strcmp(name, "debug.oulg.sf.clear")) snprintf(prop_clear, sizeof prop_clear, "%s", val ? val : "");
    return 0;
}
#define __system_property_get stub_prop_get
#define __system_property_set stub_prop_set

typedef unsigned int GLuint;
typedef int GLint;
typedef int GLsizei;
typedef unsigned int GLenum;
typedef char GLchar;
typedef float GLfloat;
#define GL_COMPILE_STATUS 0x8B81
#define GL_ACTIVE_UNIFORMS 0x8B86
#define GL_FLOAT 0x1406
typedef void (*__eglMustCastToProperFunctionPointerType)(void);

// Intercept dlsym so oulg_sf.c's resolve() uses our controlled GL function stubs.
static int hide_get_shaderiv;
static int shader_source_calls;
static int compile_calls;
static int get_shaderiv_calls;
static char last_source[65536];

static void stub_glShaderSource(GLuint shader, GLsizei count, const GLchar *const *strings, const GLint *lengths) {
    (void) shader;
    shader_source_calls++;
    size_t at = 0;
    for (GLsizei i = 0; i < count && at + 1 < sizeof last_source; i++) {
        size_t n = lengths && lengths[i] >= 0 ? (size_t) lengths[i] : strlen(strings[i]);
        if (at + n >= sizeof last_source) n = sizeof last_source - 1 - at;
        memcpy(last_source + at, strings[i], n);
        at += n;
    }
    last_source[at] = 0;
}
static void stub_glCompileShader(GLuint shader) { (void) shader; compile_calls++; }
static void stub_glGetShaderiv(GLuint shader, GLenum pname, GLint *params) {
    (void) shader;
    get_shaderiv_calls++;
    if (pname == GL_COMPILE_STATUS && params) *params = 1;
}
static __eglMustCastToProperFunctionPointerType stub_self_proc_ret;
static __eglMustCastToProperFunctionPointerType stub_eglGetProcAddress(const char *name) {
    (void) name;
    return stub_self_proc_ret;
}

static void *stub_dlsym(void *handle, const char *name) {
    (void) handle;
    if (!strcmp(name, "glShaderSource")) return (void *) stub_glShaderSource;
    if (!strcmp(name, "glCompileShader")) return (void *) stub_glCompileShader;
    if (!strcmp(name, "glGetShaderiv")) return hide_get_shaderiv ? NULL : (void *) stub_glGetShaderiv;
    if (!strcmp(name, "eglGetProcAddress")) return (void *) stub_eglGetProcAddress;
    return NULL;
}
#include <dlfcn.h>
#include <link.h>
#include <unistd.h>
static int stub_dl_iterate_phdr(int (*cb)(struct dl_phdr_info *, size_t, void *), void *data) {
    (void) cb; (void) data; return 0;
}
static ssize_t stub_readlink(const char *path, char *buf, size_t sz) {
    (void) path;
    const char *sf = "/system/bin/surfaceflinger";
    size_t n = strlen(sf);
    if (n > sz) n = sz;
    memcpy(buf, sf, n);
    return (ssize_t) n;
}
#define dlsym stub_dlsym
#define dl_iterate_phdr stub_dl_iterate_phdr
#define readlink stub_readlink
#define __attribute__(x)

// Include the REAL oulg_sf.c with stubbed headers via include path override (-I hook_stubs).
#include "oulg_sf.c"

static const char *SAMPLE_VERT =
    "#version 300 es\n"
    "in highp vec4 radii_selector;\n"
    "in highp vec4 skew;\n"
    "in highp vec4 radii_x;\n"
    "in highp vec4 radii_y;\n"
    "noperspective out highp vec2 varccoord_S0;\n"
    "out highp vec2 vTransformedCoords_2_S0;\n"
    "void main() {\n"
    "  highp vec2 pixellength = vec2(1.0);\n"
    "  highp vec4 radii_and_neighbors = radii_selector * mat4(radii_x, radii_y, radii_x.yxwz, radii_y.wzyx);\n"
    "  highp vec2 radii = radii_and_neighbors.xy;\n"
    "  highp vec2 neighbor_radii = radii_and_neighbors.zw;\n"
    "  highp vec2 vertexpos = vec2(0.0);\n"
    "  highp vec2 devcoord = vec2(0.0);\n"
    "  gl_Position = vec4(devcoord, 0.0, 1.0);\n"
    "}\n";

static const char *SAMPLE_FRAG =
    "#version 300 es\n"
    "precision mediump float;\n"
    "uniform sampler2D uTextureSampler_0_S1;\n"
    "noperspective in highp vec2 varccoord_S0;\n"
    "in highp vec2 vTransformedCoords_2_S0;\n"
    "out mediump vec4 sk_FragColor;\n"
    "void main() {\n"
    "  mediump vec4 outputCoverage_S0 = vec4(1.0);\n"
    "  mediump vec4 output_S1 = texture(uTextureSampler_0_S1, vTransformedCoords_2_S0);\n"
    "  sk_FragColor = output_S1 * outputCoverage_S0;\n"
    "}\n";

int main(void) {
    // --- Test 1: Stale-PID health reset on load ---
    health_target = 1;
    loaded();
    assert(strcmp(prop_optics, "0") == 0);
    assert(strcmp(prop_clear, "") == 0);
    assert(health_rewrite == 0);

    // --- Test 2: EXACT PR #239 regression ---
    // Simulate GOT patching / eglGetProcAddress populating real_compile BEFORE glShaderSource,
    // while real_get_shaderiv is still NULL.
    real_shader_source = stub_glShaderSource;
    real_compile = stub_glCompileShader;
    real_get_shaderiv = NULL;
    shader_source_calls = 0;
    compile_calls = 0;
    get_shaderiv_calls = 0;

    const GLchar *vsrc[1] = { SAMPLE_VERT };
    glShaderSource(10, 1, vsrc, NULL);
    assert(real_get_shaderiv == stub_glGetShaderiv);
    assert(strstr(last_source, "voulg_tag") != NULL);
    assert(strstr(last_source, "voulg_rgain") != NULL);
    assert(compile_calls == 1);
    assert(get_shaderiv_calls == 1);

    const GLchar *fsrc[1] = { SAMPLE_FRAG };
    glShaderSource(11, 1, fsrc, NULL);
    assert(strstr(last_source, "oulg_sample") != NULL);
    assert(strstr(last_source, "oulg_regional_expo") != NULL);
    assert(health_rewrite == 1);
    assert(strcmp(prop_optics, OULG_OPTICS_VERSION) == 0);
    assert(strstr(prop_clear, "o:" OULG_OPTICS_VERSION) != NULL);
    assert(strstr(prop_clear, "tm:6") != NULL);
    assert(strstr(prop_clear, "tm:2") == NULL && strstr(prop_clear, "tm:3") == NULL && strstr(prop_clear, "tm:4") == NULL);
    assert(strstr(prop_clear, "qsst:1") != NULL);

    // Dedup check: calling oulg_compile_shader(11) immediately after skips redundant recompile.
    int before_dedup = compile_calls;
    oulg_compile_shader(11);
    assert(compile_calls == before_dedup);
    // Calling a second time (no longer precompiled) forwards to real_compile without recursion.
    oulg_compile_shader(11);
    assert(compile_calls == before_dedup + 1);

    // --- Test 3: Self-reference / recursion prevention ---
    real_get_proc = stub_eglGetProcAddress;
    stub_self_proc_ret = (__eglMustCastToProperFunctionPointerType) oulg_compile_shader;
    real_compile = NULL;
    __eglMustCastToProperFunctionPointerType ret = eglGetProcAddress("glCompileShader");
    assert(ret == (__eglMustCastToProperFunctionPointerType) oulg_compile_shader);
    assert(real_compile == stub_glCompileShader); // rejected self-reference, fell back to dlsym

    // --- Test 4: Bounded REWRITE_SKIPPED when real_get_shaderiv is genuinely absent ---
    real_compile = stub_glCompileShader;
    real_get_shaderiv = NULL;
    hide_get_shaderiv = 1;
    rewrite_skip_logged = 0;
    skip_log_count = 0;
    health_rewrite = 0;
    snprintf(prop_optics, sizeof prop_optics, "0");
    for (int i = 0; i < 5; i++) glShaderSource(20 + (GLuint) i, 1, fsrc, NULL);
    assert(skip_log_count == 1); // logged once, bounded (zero per-frame spam)
    assert(health_rewrite == 0);
    assert(strcmp(prop_optics, "0") == 0);

    printf("hook_init_check: all 4 integration regression tests passed\n");
    return 0;
}
