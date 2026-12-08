// Edge diffusion (refract.h OULG_FS_GLOWD, optics 22), rendered in WebGL2 (headless Chromium,
// SwiftShader) with the same harness as edge_check.mjs:
//   node diffusion_check.mjs <work dir> [png prefix]
// Profiles 0 (heads-up), 1 (lock screen) and 2 (shade, shadetone=1) on a notification-sized card
// (720 x 300 px, radius 90). Every comparison is against the same profile with default diffusion,
// so the card's material cancels and only the edge light differs. Checks, fill and clip:
//  1. defaults: an explicit default (hudiffuse=0.35 since optics 24, kgdiffuse=0.18, shadediffuse=0)
//     draws bit for bit what no override draws. Profile 0's reference for the checks below is the
//     undiffused heads-up (hudiffuse=0), since its default now carries the approved diffusion;
//  2. black adds nothing (the diffusion is a share of the light entering at the outline);
//  3. intensity: over grey 75 %, light 4 px inside grows with the intensity (0.25 < 0.5 < 1 on 0/2;
//     0.18 (approved, = default) < 0.5 < 1 on 1) and is visible (>= 2/255 at 0.25 on 0/2);
//  4. reach: at intensity 1 the light 6 px inside grows with the reach (8 < 16 < 24), and past
//     reach + 1.5 px the card is the default one (no milky body);
//  5. smooth: along the bottom side and a corner diagonal, the light only decreases inward;
//  6. corners: at 2-10 px depth, the corner arcs' added light matches the straight sides'.
import { createRequire } from 'module';
import { execFileSync } from 'child_process';
import fs from 'fs';
import path from 'path';
import { fileURLToPath } from 'url';
const { chromium } = createRequire(import.meta.url)('playwright');

const here = path.dirname(fileURLToPath(import.meta.url));
const [work, png] = process.argv.slice(2);
const W = 800, H = 520, CARD = { x: 40, y: 110, w: 720, h: 300, r: 90 };
const exes = {};
function build(name, overrides, srcDir = null) {
  const dir = path.join(work, name);
  fs.mkdirSync(dir, { recursive: true });
  const key = srcDir || 'cur';
  if (!exes[key]) {
    const exe = path.join(work, srcDir ? 'rc_ref' : 'rc');
    const c = srcDir ? path.join(srcDir, 'refract_check.c') : path.join(here, 'refract_check.c');
    execFileSync('cc', ['-std=c99', '-I', srcDir || path.join(here, '..'), '-o', exe, c]);
    exes[key] = exe;
  }
  execFileSync(exes[key], [path.join(here, 'testdata/synthetic_dump.txt'), dir, '0', overrides || 'none=0']);
  const webgl = s => s.replace(/#extension GL_NV_shader_noperspective_interpolation : require\n/, '').replace(/noperspective /g, '');
  return { fill: webgl(fs.readFileSync(`${dir}/mod_002.frag`, 'utf8')), clip: webgl(fs.readFileSync(`${dir}/mod_004.frag`, 'utf8')) };
}
const sets = {
  def: build('def'),
  explicit: build('explicit', 'hudiffuse=0.35,hudiffreach=48,kgdiffuse=0.18,shadediffuse=0,shadediffreach=16,shadelight=0.30'),
  noKgFixed: build('noKgFixed', 'kgfixedrim=0'),
  nod: build('nod', 'hudiffuse=0'),
};
const KS = { 0: ['0.25', '0.5', '1'], 1: ['0.18', '0.5', '1'], 2: ['0.25', '0.5', '1'] };
for (const k of ['0.25', '0.5', '1']) {
  // Reach 16 explicitly: the checks below compare the heads-up reach mechanics with the shade's
  // (16 px default); the heads-up default is 48 px since optics 23.
  sets['hu' + k] = build('hu' + k, `hudiffuse=${k},hudiffreach=16`);
  sets['sh' + k] = build('sh' + k, `shadediffuse=${k}`);
}
for (const k of KS[1]) sets['kg' + k] = build('kg' + k, `kgfixedrim=0,kgdiffuse=${k}`);
// Optics 23 calibration: the device test (hudiffuse 0.25 / 0.35, reach 48) over a dark backdrop.
for (const k of ['0.25', '0.35']) sets['hud' + k] = build('hud' + k, `hudiffuse=${k},hudiffreach=48`);
sets.hudl0 = build('hudl0', 'hulight=0,hudiffuse=0.35,hudiffreach=48');
sets.hul0 = build('hul0', 'hulight=0,hudiffuse=0');
for (const r of ['8', '24']) {
  sets['hur' + r] = build('hur' + r, `hudiffuse=1,hudiffreach=${r}`);
  sets['shr' + r] = build('shr' + r, `shadediffuse=1,shadediffreach=${r}`);
}
// Tag per profile: a radius fraction inside the profile's band (strength k = 0.1 + 1.1 (f - base) / 0.15).
const BANDS = [0.55, 0.30, 0.05, 0.80], FRAC = [0.60, 0.35, 0.10, 0.875];
const tag = pf => {
  const r = Math.floor(CARD.r) - 1 + FRAC[pf];
  return { r, kp: 2 * pf + 0.1 + 1.1 * (FRAC[pf] - BANDS[pf]) / 0.15 };
};

function harness(jobs, W, H, CARD) {
  const c = document.getElementById('c'); c.width = W; c.height = H;
  const scene = kind => {
    const src = document.createElement('canvas'); src.width = W; src.height = H;
    const g = src.getContext('2d');
    const grey = /^grey(\d+)$/.exec(kind);
    const gv = grey ? Math.round(+grey[1] * 2.55) : 0;
    g.fillStyle = kind === 'white' ? '#fff' : `rgb(${gv},${gv},${gv})`;
    g.fillRect(0, 0, W, H);
    const bar = /^bar(\d+)$/.exec(kind);
    if (bar) { g.fillStyle = '#fff'; g.fillRect(+bar[1], CARD.y + CARD.h - 30, 120, 60); }
    if (kind === 'ramp') for (let y = 0; y < H; y++) {
      const v = Math.round(255 * Math.min(1, Math.max(0, 0.1 + 0.8 * (y - CARD.y) / CARD.h)));
      g.fillStyle = `rgb(${v},${v},${v})`; g.fillRect(0, y, W, 1);
    }
    const tw = W / 4, th = H / 4, q = document.createElement('canvas'); q.width = tw; q.height = th;
    const qg = q.getContext('2d'); qg.filter = kind === 'ramp' ? 'none' : 'blur(1px)'; qg.drawImage(src, 0, 0, tw, th);
    return qg.getImageData(0, 0, tw, th).data;
  };
  const gl = c.getContext('webgl2', { antialias: false, preserveDrawingBuffer: true });
  const t = gl.createTexture(); gl.bindTexture(gl.TEXTURE_2D, t);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MIN_FILTER, gl.LINEAR); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_MAG_FILTER, gl.LINEAR);
  gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_S, gl.CLAMP_TO_EDGE); gl.texParameteri(gl.TEXTURE_2D, gl.TEXTURE_WRAP_T, gl.CLAMP_TO_EDGE);
  const hs = [CARD.w / 2, CARD.h / 2];
  const vsFill = (kp, r) => `#version 300 es
in vec2 p; flat out mediump vec4 vcolor_S0; out highp vec2 varccoord_S0; out highp vec2 vTransformedCoords_2_S0;
flat out highp vec4 voulg_tag; out highp vec2 voulg_vp;
void main() { vec2 dev = vec2(${CARD.x + hs[0]}.0, ${CARD.y + hs[1]}.0) + p * vec2(${hs[0]}.0, ${hs[1]}.0);
  vcolor_S0 = vec4(1.0); varccoord_S0 = vec2(0.0, 1.0); vTransformedCoords_2_S0 = dev / vec2(${W}.0, ${H}.0);
  voulg_tag = vec4(${kp}, ${r}, ${hs[0]}.0, ${hs[1]}.0); voulg_vp = p;
  gl_Position = vec4(dev.x / ${W}.0 * 2.0 - 1.0, 1.0 - dev.y / ${H}.0 * 2.0, 0.0, 1.0); }`;
  const vsClip = `#version 300 es
in vec2 p; out highp vec2 vTransformedCoords_2_S0;
void main() { vec2 dev = (p * 0.5 + 0.5) * vec2(${W}.0, ${H}.0);
  vTransformedCoords_2_S0 = dev / vec2(${W}.0, ${H}.0); gl_Position = vec4(dev.x / ${W}.0 * 2.0 - 1.0, 1.0 - dev.y / ${H}.0 * 2.0, 0.0, 1.0); }`;
  const program = (vs, fs) => {
    const pr = gl.createProgram();
    for (const [type, s] of [[gl.VERTEX_SHADER, vs], [gl.FRAGMENT_SHADER, fs]]) {
      const sh = gl.createShader(type); gl.shaderSource(sh, s); gl.compileShader(sh);
      if (!gl.getShaderParameter(sh, gl.COMPILE_STATUS)) throw new Error(gl.getShaderInfoLog(sh));
      gl.attachShader(pr, sh);
    }
    gl.bindAttribLocation(pr, 0, 'p'); gl.linkProgram(pr);
    if (!gl.getProgramParameter(pr, gl.LINK_STATUS)) throw new Error(gl.getProgramInfoLog(pr));
    return pr;
  };
  const buf = gl.createBuffer(); gl.bindBuffer(gl.ARRAY_BUFFER, buf);
  gl.bufferData(gl.ARRAY_BUFFER, new Float32Array([-1, -1, 1, -1, -1, 1, 1, 1]), gl.STATIC_DRAW);
  gl.enableVertexAttribArray(0); gl.vertexAttribPointer(0, 2, gl.FLOAT, false, 0, 0);
  const out = {}, scenes = {};
  for (const job of jobs) {
    if (!scenes[job.scene]) scenes[job.scene] = new Uint8Array(scene(job.scene));
    gl.texImage2D(gl.TEXTURE_2D, 0, gl.RGBA8, W / 4, H / 4, 0, gl.RGBA, gl.UNSIGNED_BYTE, scenes[job.scene]);
    const pr = program(job.clip ? vsClip : vsFill(job.kp, job.r), job.fs); gl.useProgram(pr);
    gl.uniform1i(gl.getUniformLocation(pr, 'uTextureSampler_0_S1'), 0);
    if (job.clip) {
      gl.uniform2f(gl.getUniformLocation(pr, 'u_skRTFlip'), H, -1);
      gl.uniform4f(gl.getUniformLocation(pr, 'uinnerRect_S2'), CARD.x + job.r, CARD.y + job.r, CARD.x + CARD.w - job.r, CARD.y + CARD.h - job.r);
      gl.uniform2f(gl.getUniformLocation(pr, 'uradiusPlusHalf_S2'), job.r + 0.5, 1 / (job.r + 0.5));
    }
    gl.clearColor(0, 0, 0, 0); gl.clear(gl.COLOR_BUFFER_BIT); gl.drawArrays(gl.TRIANGLE_STRIP, 0, 4);
    const px = new Uint8Array(W * H * 4); gl.readPixels(0, 0, W, H, gl.RGBA, gl.UNSIGNED_BYTE, px);
    let s = ''; for (let i = 0; i < px.length; i += 0x8000) s += String.fromCharCode.apply(null, px.subarray(i, i + 0x8000));
    out[job.key] = { px: btoa(s), png: job.png ? c.toDataURL('image/png') : null };
  }
  return out;
}

const jobs = [];
const job = (set, prog, pf, scene) => {
  const { r, kp } = tag(pf), key = `${set}/${prog}/p${pf}/${scene}`;
  jobs.push({ key, fs: sets[set][prog], clip: prog === 'clip', r, kp, scene, png: !!png && scene === 'grey75' });
};
const PROGS = ['fill', 'clip'];
const NAMES = { 0: 'hu', 1: 'kg', 2: 'sh' };
const base = pf => pf === 1 ? 'noKgFixed' : pf === 0 ? 'nod' : 'def';
for (const prog of PROGS) for (const pf of [0, 1, 2]) {
  for (const s of ['black', 'grey50', 'grey75', 'white']) {
    job(base(pf), prog, pf, s); job('explicit', prog, pf, s); if (pf === 0) job('def', prog, pf, s);
    for (const k of KS[pf]) job(NAMES[pf] + k, prog, pf, s);
  }
  if (pf !== 1) for (const r of ['8', '24']) job(NAMES[pf] + 'r' + r, prog, pf, 'grey75');
}
for (const prog of PROGS) for (const s of ['grey25', 'grey50', 'black']) {
  for (const k of ['0.25', '0.35']) job('hud' + k, prog, 0, s);
  job('nod', prog, 0, s); job('hudl0', prog, 0, s); job('hul0', prog, 0, s);
}
// Profile 1 with its fixed rim at default too (explicit vs def), so the explicit set is checked
// against the production text.
for (const prog of PROGS) for (const s of ['black', 'grey75']) job('def', prog, 1, s);

const browser = await chromium.launch({ args: ['--use-angle=swiftshader', '--enable-unsafe-swiftshader'] });
const page = await browser.newPage();
await page.setContent('<canvas id="c"></canvas>');
const res = await page.evaluate(`(${harness.toString()})(${JSON.stringify(jobs)}, ${W}, ${H}, ${JSON.stringify(CARD)})`);
await browser.close();
const img = Object.fromEntries(Object.entries(res).map(([k, v]) => [k, Uint8Array.from(Buffer.from(v.px, 'base64'))]));
if (png) for (const [k, v] of Object.entries(res)) if (v.png) fs.writeFileSync(`${png}${k.replace(/\//g, '_')}.png`, Buffer.from(v.png.split(',')[1], 'base64'));

let failures = 0;
const check = (ok, msg) => { if (!ok) { failures++; console.log('FAIL: ' + msg); } };
const at = (im, x, y, ch) => im[((H - 1 - y) * W + x) * 4 + ch] / 255;
// Added light (red channel) of set a over set b at a pixel.
const add = (a, b, x, y) => at(a, x, y, 0) - at(b, x, y, 0);
const geo = (x, y, r) => {
  const qx = x + 0.5 - (CARD.x + CARD.w / 2), qy = y + 0.5 - (CARD.y + CARD.h / 2);
  const wx = Math.abs(qx) - (CARD.w / 2 - r), wy = Math.abs(qy) - (CARD.h / 2 - r);
  const d = r - Math.hypot(Math.max(wx, 0), Math.max(wy, 0)) - Math.min(Math.max(wx, wy), 0);
  return { d, corner: wx > 0 && wy > 0 };
};
const bottomY = d => CARD.y + CARD.h - 1 - d;
for (const prog of PROGS) for (const pf of [0, 1, 2]) {
  const n = NAMES[pf], I = (set, s) => img[`${set}/${prog}/p${pf}/${s}`], B = s => I(base(pf), s);
  const r = tag(pf).r;
  // 1. Explicit defaults.
  let ident = 0;
  for (const s of ['black', 'grey75']) {
    const a = I('explicit', s), b = img[`def/${prog}/p${pf}/${s}`];
    for (let i = 0; i < a.length; i++) ident = Math.max(ident, Math.abs(a[i] - b[i]));
  }
  check(ident === 0, `p${pf} ${prog}: explicit default diffusion differs from the default by ${ident}/255`);
  // 2. Black.
  let black = 0;
  for (const k of KS[pf].slice(1)) {
    const a = I(n + k, 'black'), b = B('black');
    for (let i = 0; i < a.length; i++) if ((i & 3) !== 3) black = Math.max(black, Math.abs(a[i] - b[i]));
  }
  check(black <= 1, `p${pf} ${prog}: diffusion lights a black backdrop (${black}/255)`);
  // 3. Intensity at 4 px.
  const ks = KS[pf];
  const at8 = ks.map(k => add(I(n + k, 'grey75'), B('grey75'), 400, bottomY(4)));
  for (let i = 1; i < at8.length; i++) check(at8[i] > at8[i - 1], `p${pf} ${prog}: intensity not increasing at 4 px (${at8.map(v => v.toFixed(4)).join(', ')})`);
  if (pf !== 1) check(at8[0] >= 2 / 255, `p${pf} ${prog}: intensity 0.25 invisible at 4 px over grey 75 (${at8[0].toFixed(4)})`);
  else check(Math.abs(at8[0]) <= 1 / 255, `p1 ${prog}: kgdiffuse 0.18 is not the approved veil (${at8[0].toFixed(4)})`);
  // 4. Reach (profiles 0/2: dreach; profile 1 keeps sf.kgdepth, checked in edge_check.mjs).
  let reachLine = '';
  if (pf !== 1) {
    const at12 = ['r8', '1', 'r24'].map(k => add(I(n + k, 'grey75'), B('grey75'), 400, bottomY(6)));
    check(at12[0] < at12[1] && at12[1] < at12[2], `p${pf} ${prog}: reach not increasing at 6 px (${at12.map(v => v.toFixed(4)).join(', ')})`);
    let past = 0;
    for (const [k, reach] of [['r8', 8], ['1', 16], ['r24', 24], ['0.5', 16]])
      for (let y = CARD.y; y < CARD.y + CARD.h; y += 3) for (let x = CARD.x; x < CARD.x + CARD.w; x += 3) {
        if (geo(x, y, r).d > reach + 1.5) past = Math.max(past, Math.abs(add(I(n + k, k.startsWith('r') ? 'grey75' : 'grey75'), B('grey75'), x, y)));
      }
    check(past <= 1 / 255, `p${pf} ${prog}: diffusion past its reach (${(past * 255).toFixed(1)}/255)`);
    reachLine = `, 6 px at reach 8/16/24 ${at12.map(v => v.toFixed(4)).join('/')}, past reach ${(past * 255).toFixed(1)}/255`;
  }
  // 5. Monotonic inward (total output over white and grey 75, bottom column and corner diagonal).
  let rise = 0;
  for (const s of ['grey75', 'white']) for (const k of KS[pf].slice(1)) {
    const im = I(n + k, s), b = B(s);
    let prev = Infinity;
    for (let d = 1; d < 40; d++) { const v = add(im, b, 400, bottomY(d)); rise = Math.max(rise, v - prev); prev = v; }
    const cx = CARD.x + r, cy = CARD.y + CARD.h - r, q = Math.SQRT1_2;
    prev = Infinity;
    for (let d = 1.5; d < 40; d += 1) {
      const v = add(im, b, Math.floor(cx - (r - d) * q), Math.floor(cy + (r - d) * q));
      rise = Math.max(rise, v - prev); prev = v;
    }
  }
  check(rise <= 2 / 255, `p${pf} ${prog}: added light rises inward (+${(rise * 255).toFixed(1)}/255)`);
  // 6. Corners vs sides at the same depth (added light at intensity 2 over grey 75).
  const side = [], arc = [];
  for (let y = CARD.y; y < CARD.y + CARD.h; y++) for (let x = CARD.x; x < CARD.x + CARD.w; x++) {
    const g = geo(x, y, r);
    if (g.d < 2 || g.d > 10) continue;
    (g.corner ? arc : side).push(add(I(n + '1', 'grey75'), B('grey75'), x, y));
  }
  const m = a => a.reduce((s, v) => s + v, 0) / Math.max(a.length, 1);
  check(Math.abs(m(arc) - m(side)) <= Math.max(1.5 / 255, 0.12 * m(side)), `p${pf} ${prog}: corner ${m(arc).toFixed(4)} vs side ${m(side).toFixed(4)}`);
  // Lit backdrop: white, intensity 1, 4 px inside.
  const white4 = add(I(n + '1', 'white'), B('white'), 400, bottomY(4));
  console.log(`p${pf} ${prog}: explicit default ${ident}/255, black ${black}/255, 4 px at ${ks.join('/')} ${at8.map(v => v.toFixed(4)).join('/')}`
    + `${reachLine}, max inward rise ${(rise * 255).toFixed(1)}/255, corner ${m(arc).toFixed(4)} vs side ${m(side).toFixed(4)}, white x1 at 4 px +${white4.toFixed(4)}`);
}
// 7. Optics 23: the heads-up diffusion is visible over a dark backdrop (grey 25 ~ the device's blue
// wallpaper) at the values the device tested, grows with the backdrop's luma, adds nothing over
// black, and does not need the rim light (hulight 0).
for (const prog of PROGS) {
  const I = (set, s) => img[`${set}/${prog}/p0/${s}`];
  const a = ['0.25', '0.35'].map(k => add(I('hud' + k, 'grey25'), I('nod', 'grey25'), 400, bottomY(8)));
  const a50 = add(I('hud0.35', 'grey50'), I('nod', 'grey50'), 400, bottomY(8));
  const l0 = add(I('hudl0', 'grey25'), I('hul0', 'grey25'), 400, bottomY(8));
  const blk = add(I('hud0.35', 'black'), I('nod', 'black'), 400, bottomY(8));
  check(a[0] >= 8 / 255 && a[1] > a[0], `p0 ${prog}: hudiffuse 0.25/0.35 at 8 px over grey 25 not visible (${a.map(v => (v * 255).toFixed(1)).join('/')}/255)`);
  // The veil's opacity grows with the luma, but so does the body under it, so the visible step
  // over grey 50 is at least grey 25's (not strictly more): what it adds is a(white - body).
  check(a50 >= a[1] - 1 / 255, `p0 ${prog}: diffusion falls on a brighter backdrop (${(a[1] * 255).toFixed(1)} vs ${(a50 * 255).toFixed(1)}/255)`);
  check(l0 >= 8 / 255, `p0 ${prog}: diffusion vanishes with hulight 0 (${(l0 * 255).toFixed(1)}/255)`);
  check(Math.abs(blk) <= 1 / 255, `p0 ${prog}: diffusion lights black (${(blk * 255).toFixed(1)}/255)`);
  console.log(`p0 ${prog}: 8 px over grey 25 at 0.25/0.35 +${a.map(v => (v * 255).toFixed(1)).join('/')}/255, grey 50 at 0.35 +${(a50 * 255).toFixed(1)}/255, hulight 0 +${(l0 * 255).toFixed(1)}/255, black ${(blk * 255).toFixed(1)}/255`);
}
console.log(failures ? `diffusion_check: ${failures} failure(s)` : 'diffusion_check: all checks passed');
process.exit(failures ? 1 : 0);
