// WP2 dynamic crossfade diagnostic (SF_XFADE_DRAW / SF_XFADE_SUM), pure state, no GL and no I/O:
// the GL glue in oulg_sf.c feeds it and prints what it returns, and tools/xfade_diag_check.c tests it.
//
// RenderEngine's small-radius blur (r < 10) draws mix(original, blurred, mixFactor) with
// mixFactor = r / 10 in a two-image program. The value is a per-draw uniform: reading it once at
// glUseProgram (the earlier probe) returns the previous draw's value. Here the uniform writes are
// tracked instead, against the location found after each successful link of that program, so a
// program id reused by Skia (deleted, recreated, relinked) gets a new generation and a new location.
#ifndef OULG_XFADE_DIAG_H
#define OULG_XFADE_DIAG_H

#define XFD_PROGRAMS 32
/** A change smaller than this is the same k (1/255 of a mix is invisible). */
#define XFD_EPS 0.004f
/** At most this many SF_XFADE_DRAW lines per second; the summary carries the rest. */
#define XFD_LINES_PER_S 20
#define XFD_SUMMARY_MS 1000

struct xfd_program {
    unsigned id, gen;
    int loc;            // mixFactor location after the last link, -1 unknown
    unsigned draws;     // uniform writes observed since the last summary
    float k, kmin, kmax;
    float logged;       // last k printed, < 0 none
};
struct xfd_state {
    struct xfd_program p[XFD_PROGRAMS];
    int count;
    int current;        // index of the bound crossfade program, -1 otherwise
    long long window_ms, summary_ms;
    int lines;
    unsigned dropped;
};

static inline void xfd_init(struct xfd_state *s) {
    s->count = 0; s->current = -1; s->window_ms = 0; s->summary_ms = 0; s->lines = 0; s->dropped = 0;
}
static inline int xfd_find(const struct xfd_state *s, unsigned id) {
    for (int i = 0; i < s->count; i++) if (s->p[i].id == id) return i;
    return -1;
}
/** A program that has a crossfade fragment shader attached. Idempotent; full table drops new ones. */
static inline int xfd_attach(struct xfd_state *s, unsigned id) {
    int i = xfd_find(s, id);
    if (i >= 0 || s->count >= XFD_PROGRAMS) return i;
    i = s->count++;
    s->p[i].id = id; s->p[i].gen = 0; s->p[i].loc = -1;
    s->p[i].draws = 0; s->p[i].k = -1.0f; s->p[i].kmin = 2.0f; s->p[i].kmax = -1.0f; s->p[i].logged = -1.0f;
    return i;
}
/** After glLinkProgram: a new generation with the location found now (-1 when absent). */
static inline void xfd_linked(struct xfd_state *s, unsigned id, int loc) {
    int i = xfd_find(s, id);
    if (i < 0) return;
    s->p[i].gen++;
    s->p[i].loc = loc;
    s->p[i].logged = -1.0f;
}
static inline void xfd_bind(struct xfd_state *s, unsigned id) {
    int i = xfd_find(s, id);
    s->current = i >= 0 && s->p[i].loc >= 0 ? i : -1;
}
/**
 * A float uniform written to the bound program. Returns 1 when a SF_XFADE_DRAW line is due for
 * this value (first value of a generation, or a change beyond XFD_EPS, within the line budget).
 */
static inline int xfd_uniform(struct xfd_state *s, int loc, float v, long long now) {
    if (s->current < 0 || s->current >= s->count) return 0;
    struct xfd_program *p = &s->p[s->current];
    if (loc != p->loc) return 0;
    p->draws++;
    p->k = v;
    if (v < p->kmin) p->kmin = v;
    if (v > p->kmax) p->kmax = v;
    if (p->logged >= 0.0f && (v - p->logged < XFD_EPS && p->logged - v < XFD_EPS)) return 0;
    if (now - s->window_ms >= 1000) { s->window_ms = now; s->lines = 0; }
    if (s->lines >= XFD_LINES_PER_S) { s->dropped++; return 0; }
    s->lines++;
    p->logged = v;
    return 1;
}
/** 1 when a summary is due (at most once a second, only after draws). The caller prints and resets. */
static inline int xfd_summary_due(const struct xfd_state *s, long long now) {
    if (now - s->summary_ms < XFD_SUMMARY_MS) return 0;
    for (int i = 0; i < s->count; i++) if (s->p[i].draws) return 1;
    return 0;
}
static inline void xfd_summary_reset(struct xfd_state *s, long long now) {
    s->summary_ms = now;
    s->dropped = 0;
    for (int i = 0; i < s->count; i++) { s->p[i].draws = 0; s->p[i].kmin = 2.0f; s->p[i].kmax = -1.0f; }
}
/** The mixing uniform of RenderEngine's crossfade effect, as Skia names it in generated GLSL. */
static inline int xfd_is_mix_name(const char *name) {
    for (const char *c = name; c && *c; c++)
        if ((c[0] == 'm' || c[0] == 'M') && c[1] == 'i' && c[2] == 'x' && c[3] == 'F' && c[4] == 'a') return 1;
    return 0;
}

#endif
