// Host check for refract.h: splits a device dump (oulg_shaders.txt) into orig_NNN.{vert,frag}, writes
// each rewrite as mod_NNN.{vert,frag} (vertex shaders also as min_NNN.vert, the zero-output
// fallback), for glslangValidator, including a link of each fragment rewrite against the vertex
// rewrites. The third argument is diagnostic mode (0=off, 1=tag tint, 2=KG sampled-luma map, 3=field
// shift map, 4=blur radius map; see refract.h);
// a fourth overrides profile 1
// parameters, e.g. "core=48,taps=24,rim=0,spec=0" (core taps ramp sat tone rim spec flat level cool tilt line ccap fcap cdim glow gradient band
// bodylens blurexp); hubloom, hucore, hutaps, huramp and huedge set profile 0's; qslight, qswidth,
// qsfloor, qscap, qslens and qsbody profile 3's; hulight, kglight and shadelight the edge light gain of
// profiles 0, 1 and 2 (0: none), kgdepth the KG inward-veil maximum reach (px), not rim width;
// huclear/kgclear (0, 1, 2) select Clear Glass and hc<name>/kc<name> set its parameters (band amp body
// body2 edge core blurexp fold lift; kc only: veil level dim knee sat cool; hc only: sat scrim scrimmax adapt neutral kernel). Build:
// gcc -I.. -o rc refract_check.c
#include "refract.h"
static void put(const char *dir, const char *kind, int idx, const char *ext, const char *text) {
    char path[512]; snprintf(path, sizeof path, "%s/%s_%03d.%s", dir, kind, idx, ext);
    FILE *o = fopen(path, "w"); fputs(text, o); fclose(o);
}
// One clear parameter of profile i (hc<name> for 0, kc<name> for 1), named after its property suffix.
static void clear_key(struct oulg_clear *c, int i, const char *k, float v) {
    if (!strcmp(k, "band")) c->band[i] = v; else if (!strcmp(k, "amp")) c->amp[i] = v;
    else if (!strcmp(k, "body")) c->body[i] = v; else if (!strcmp(k, "body2")) c->body2[i] = v;
    else if (!strcmp(k, "edge")) c->edge[i] = v; else if (!strcmp(k, "core")) c->core[i] = v;
    else if (!strcmp(k, "blurexp")) c->blurexp[i] = v;
    else if (!strcmp(k, "fold")) c->fold[i] = v; else if (!strcmp(k, "lift")) c->lift[i] = v;
    else if (i == 0 && !strcmp(k, "neutral")) c->neutral = v;
    else if (i == 1 && !strcmp(k, "veil")) c->veil = v; else if (i == 1 && !strcmp(k, "level")) c->level = v;
    else if (i == 1 && !strcmp(k, "dim")) c->dim = v; else if (i == 1 && !strcmp(k, "knee")) c->knee = v;
    else if (i == 1 && !strcmp(k, "sat")) c->sat = v; else if (i == 1 && !strcmp(k, "cool")) c->cool = v;
    else if (i == 0 && !strcmp(k, "sat")) c->hsat = v;
    else if (i == 0 && !strcmp(k, "scrim")) c->scrim = v; else if (i == 0 && !strcmp(k, "scrimmax")) c->scrimmax = v;
    else if (i == 0 && !strcmp(k, "adapt")) c->adapt = v;
    else if (i == 0 && !strcmp(k, "kernel")) c->kernel = (int) v;
    else if (i == 0 && !strcmp(k, "hlneutral")) c->hlneutral = v;
    else if (!strcmp(k, "disp")) c->disp[i] = v;
}
int main(int argc, char **argv) {
    int dbg = argc > 3 ? atoi(argv[3]) : 1;
    struct oulg_profile prof[OULG_PROFILES] = {OULG_PROFILES_DEFAULT[0], OULG_PROFILES_DEFAULT[1], OULG_PROFILES_DEFAULT[2], OULG_PROFILES_DEFAULT[3]};
    float kgfixedrim = 1.0f;
    struct oulg_clear clear = OULG_CLEAR_DEFAULT;
    for (char *kv = argc > 4 ? strtok(argv[4], ",") : NULL; kv; kv = strtok(NULL, ",")) {
        char *eq = strchr(kv, '=');
        if (!eq) continue;
        *eq = 0;
        float v = strtof(eq + 1, NULL);
        if (!strcmp(kv, "core")) prof[1].core = v; else if (!strcmp(kv, "taps")) prof[1].taps = (int) v;
        else if (!strcmp(kv, "ramp")) prof[1].ramp = v; else if (!strcmp(kv, "sat")) prof[1].sat = v;
        else if (!strcmp(kv, "tone")) prof[1].tone = v; else if (!strcmp(kv, "rim")) prof[1].rim = v;
        else if (!strcmp(kv, "spec")) prof[1].spec = v;
        else if (!strcmp(kv, "flat")) prof[1].flat = v; else if (!strcmp(kv, "level")) prof[1].level = v;
        else if (!strcmp(kv, "cool")) prof[1].cool = v; else if (!strcmp(kv, "tilt")) prof[1].tilt = v;
        else if (!strcmp(kv, "line")) prof[1].line = v;
        else if (!strcmp(kv, "kgfixedrim")) kgfixedrim = v;
        else if (!strcmp(kv, "ccap")) prof[1].ccap = v;
        else if (!strcmp(kv, "fcap")) prof[1].fcap = v;
        else if (!strcmp(kv, "cdim")) prof[1].cdim = v;
        else if (!strcmp(kv, "glow")) prof[1].glow = v;
        else if (!strcmp(kv, "gradient")) prof[1].gradient = v;
        else if (!strcmp(kv, "band")) prof[1].band = v;
        else if (!strcmp(kv, "bodylens")) prof[1].lensbody = v;
        else if (!strcmp(kv, "blurexp")) prof[1].blurexp = v;
        else if (!strcmp(kv, "kgedge")) prof[1].edge = v;
        else if (!strcmp(kv, "kgblur")) prof[1].blur = v;
        else if (!strcmp(kv, "kgrefract")) prof[1].refract = v;
        else if (!strcmp(kv, "hubloom")) prof[0].bloom = v;
        else if (!strcmp(kv, "hubodylens")) prof[0].lensbody = v;
        else if (!strcmp(kv, "hublur")) prof[0].blur = v;
        else if (!strcmp(kv, "hurefract")) prof[0].refract = v;
        else if (!strcmp(kv, "hucore")) prof[0].core = v; else if (!strcmp(kv, "hutaps")) prof[0].taps = (int) v;
        else if (!strcmp(kv, "huramp")) prof[0].ramp = v; else if (!strcmp(kv, "huedge")) prof[0].edge = v;
        else if (!strcmp(kv, "qslight")) prof[3].light = v; else if (!strcmp(kv, "qswidth")) prof[3].lwidth = v;
        else if (!strcmp(kv, "qsfloor")) prof[3].lfloor = v; else if (!strcmp(kv, "qscap")) prof[3].lcap = v;
        else if (!strcmp(kv, "qslens")) prof[3].lens = v; else if (!strcmp(kv, "qsbody")) prof[3].body = v;
        else if (!strcmp(kv, "hulight")) prof[0].light = v; else if (!strcmp(kv, "kglight")) prof[1].light = v;
        else if (!strcmp(kv, "kgdepth")) prof[1].lwidth = v;
        else if (!strcmp(kv, "shadelight")) prof[2].light = v;
        else if (!strcmp(kv, "hudiffuse")) prof[0].diffuse = v; else if (!strcmp(kv, "hudiffreach")) prof[0].dreach = v;
        else if (!strcmp(kv, "kgdiffuse")) prof[1].diffuse = v;
        else if (!strcmp(kv, "shadediffuse")) prof[2].diffuse = v; else if (!strcmp(kv, "shadediffreach")) prof[2].dreach = v;
        // Clear Glass (debug.oulg.sf.huclear/kgclear and the hc*/kc* properties of oulg_sf.c).
        else if (!strcmp(kv, "huclear")) clear.mode[0] = (int) v;
        else if (!strcmp(kv, "kgclear")) clear.mode[1] = (int) v;
        // Unlocked-shade refraction (debug.oulg.sf.shaderefract and the sr* properties).
        else if (!strcmp(kv, "shaderefract")) clear.smode = (int) v;
        else if (!strcmp(kv, "srband")) clear.sband = v; else if (!strcmp(kv, "sramp")) clear.samp = v;
        else if (!strcmp(kv, "srbody")) clear.sbody = v; else if (!strcmp(kv, "sredge")) clear.sedge = v;
        else if (!strcmp(kv, "srcore")) clear.score = v; else if (!strcmp(kv, "srdim")) clear.sdim = v;
        else if (!strcmp(kv, "srlight")) clear.slight = v;
        else if (!strcmp(kv, "srfilter")) clear.sfilter = (int) v;
        else if (!strcmp(kv, "srlong")) clear.slong = v;
        else if (!strcmp(kv, "srrim")) clear.srim = v;
        else if (!strcmp(kv, "srdisp")) clear.srdisp = v;
        else if (!strcmp(kv, "srglint")) clear.srglint = v;
        else if (!strcmp(kv, "srlip")) clear.srlip = v;
        else if (!strcmp(kv, "srgleam")) clear.srgleam = v;
        else if (!strcmp(kv, "srclear")) clear.srclear = (int) v;
        else if (!strcmp(kv, "qsclear")) clear.qsclear = (int) v;
        else if (!strcmp(kv, "kcpool")) clear.kcpool = v;
        else if (!strcmp(kv, "srpool")) clear.srpool = v;
        else if (!strcmp(kv, "kctint")) clear.kctint = v;
        else if (!strcmp(kv, "kchair")) clear.kchair = v;
        else if (!strcmp(kv, "kcwrap")) clear.kcwrap = v;
        else if (!strcmp(kv, "srdiag")) clear.sdiag = (int) v;
        else if (!strcmp(kv, "srstruct")) clear.sstruct = v; else if (!strcmp(kv, "srstructreach")) clear.sreach = v;
        else if (!strcmp(kv, "srstructlo")) clear.slo = v; else if (!strcmp(kv, "srstructtaps")) clear.staps = (int) v;
        else if (!strcmp(kv, "srstructdiag")) clear.stdiag = (int) v;
        else if (!strcmp(kv, "srtonemap")) clear.srtonemap = (int) v;
        else if (!strcmp(kv, "qsstruct")) clear.qsst = (int) v;
        else if (!strcmp(kv, "grid6") && v == 1) clear.qsproof = 2;
        else if (!strcmp(kv, "qsxfade")) clear.qsxfade = v;
        // InstallerX dialog lens (debug.oulg.sf.ix and the ix* properties).
        else if (!strcmp(kv, "ix")) clear.ixmode = (int) v;
        else if (!strcmp(kv, "ixlens")) clear.ixlens = v; else if (!strcmp(kv, "ixband")) clear.ixband = v;
        else if (!strcmp(kv, "ixamp")) clear.ixamp = v; else if (!strcmp(kv, "ixdisp")) clear.ixdisp = v;
        else if (!strcmp(kv, "ixlift")) clear.ixlift = v; else if (!strcmp(kv, "ixsat")) clear.ixsat = v;
        else if (!strcmp(kv, "ixlight")) clear.ixlight = v; else if (!strcmp(kv, "ixlwidth")) clear.ixlwidth = v;
        else if (!strcmp(kv, "ixbody")) clear.ixbody = v; else if (!strcmp(kv, "ixrim")) clear.ixrim = v;
        else if (!strcmp(kv, "ixline")) clear.ixline = v; else if (!strcmp(kv, "ixprism")) clear.ixprism = v;
        else if (!strcmp(kv, "ixspec")) clear.ixspec = v; else if (!strcmp(kv, "ixveil")) clear.ixveil = v;
        else if (!strcmp(kv, "ixundim")) clear.ixundim = v;
        else if (!strcmp(kv, "ixabsorb")) clear.ixabsorb = v;
        else if (kv[0] == 'h' && kv[1] == 'c') clear_key(&clear, 0, kv + 2, v);
        else if (kv[0] == 'k' && kv[1] == 'c') clear_key(&clear, 1, kv + 2, v);
    }
    oulg_kg_fixed_rim(&prof[1], kgfixedrim);
    FILE *f = fopen(argv[1], "rb"); fseek(f, 0, SEEK_END); long n = ftell(f); fseek(f, 0, SEEK_SET);
    char *t = malloc(n + 1); if (fread(t, 1, n, f) != (size_t) n) return 1; t[n] = 0; fclose(f);
    const char *mark = "\n===== SRC n=";
    char *p = strstr(t, mark); int vs = 0, fs = 0, total = 0;
    while (p) {
        char *hdrEnd = strstr(p + 1, "=====\n"); hdrEnd = strstr(hdrEnd + 5, "\n") + 1;
        int idx = atoi(p + strlen(mark));
        char *next = strstr(hdrEnd, mark);
        size_t len = next ? (size_t)(next - hdrEnd) : strlen(hdrEnd);
        char *other = strstr(hdrEnd, "\n===== ");
        if (other && (size_t) (other - hdrEnd) < len) len = (size_t) (other - hdrEnd);
        char *src = malloc(len + 1); memcpy(src, hdrEnd, len); src[len] = 0;
        total++;
        int vertex = strstr(src, "gl_Position") != NULL;
        const char *ext = vertex ? "vert" : "frag";
        put(argv[2], "orig", idx, ext, src);
        int tm = oulg_tonemap_on(&clear);
        struct oulg_clear vc = clear;
        oulg_fix_clear(&vc);
        char *out = vertex ? oulg_rewrite_vertex_ix(src, 1, tm, oulg_ix_on(&vc)) : oulg_rewrite_fragment_cl(src, dbg, prof, &clear);
        if (!out && !vertex) out = oulg_rewrite_clip_cl(src, dbg, prof, &clear);
        if (out) { put(argv[2], "mod", idx, ext, out); free(out); if (vertex) vs++; else fs++; }
        if (vertex && (out = oulg_rewrite_vertex_ex(src, 0, tm))) { put(argv[2], "min", idx, ext, out); free(out); }
        free(src); p = next;
    }
    printf("total=%d vertex=%d fragment=%d\n", total, vs, fs);
}
