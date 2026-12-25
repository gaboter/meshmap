// Следы. За день у сотни игроков набирается миллион точек, поэтому их рисует видеокарта:
// точки лежат в её памяти, а на каждый кадр меняются только время и место экрана.
import { vitalsColors } from '../lib/colors.js'
import { metersAt, latOf } from '../lib/geo.js'
import { Track } from './track.js'

/** Ширина на земле и наименьшая на экране. */
const METERS = 2
const LEAST = 4
const PALE = 0.3

/** Цвета состояний одного бойца в том виде, в каком их берёт видеокарта. */
const parts = color => [1, 3, 5].map(at => parseInt(color.slice(at, at + 2), 16) / 255)
const forCard = number => new Float32Array(vitalsColors(number).flatMap(parts))

const VERTEX = `#version 300 es
precision highp float;
layout(location = 0) in vec2 from;
layout(location = 1) in vec2 to;
layout(location = 2) in float fromTime;
layout(location = 3) in float toTime;
layout(location = 4) in uint kind;
uniform vec2 shift;
uniform vec2 screen;
uniform vec2 span;
uniform float scale;
uniform float radius;
uniform vec3 colors[3];
out vec2 at;
flat out vec2 start;
flat out vec2 end;
flat out vec3 color;

void main() {
  // Кусок виден, пока его время попадает в окно. По краям окна он обрезан.
  float first = max(fromTime, span.x);
  float last = min(toTime, span.y);
  if (kind > 2u || first > last) {
    gl_Position = vec4(2.0, 2.0, 0.0, 1.0);
    return;
  }
  float time = max(toTime - fromTime, 1e-6);
  start = mix(from, to, (first - fromTime) / time) * scale + shift;
  end = mix(from, to, (last - fromTime) / time) * scale + shift;
  color = colors[kind];

  vec2 along = end - start;
  float size = length(along);
  along = size > 1e-4 ? along / size : vec2(1.0, 0.0);
  vec2 across = vec2(-along.y, along.x);
  vec2 corner = vec2(gl_VertexID & 1, gl_VertexID >> 1) * 2.0 - 1.0;
  float wide = radius + 1.0;
  at = (corner.x < 0.0 ? start : end) + (along * corner.x + across * corner.y) * wide;
  gl_Position = vec4(at / screen * 2.0 - 1.0, 0.0, 1.0);
  gl_Position.y = -gl_Position.y;
}`

const FRAGMENT = `#version 300 es
precision highp float;
in vec2 at;
flat in vec2 start;
flat in vec2 end;
flat in vec3 color;
uniform float radius;
uniform float alpha;
out vec4 result;

void main() {
  vec2 line = end - start;
  float along = clamp(dot(at - start, line) / max(dot(line, line), 1e-6), 0.0, 1.0);
  float inside = clamp(radius + 0.5 - distance(at, start + line * along), 0.0, 1.0);
  result = vec4(color, 1.0) * inside * alpha;
}`

export class Tracks {
  /** Что рисовать: `{ track, color, from, to, pale }`. Время в секундах от начала дня. */
  shown = []

  constructor(view) {
    this.view = view
    this.canvas = view.addCanvas(() => this.paint())
    this.gl = this.canvas.getContext('webgl2', { antialias: false, premultipliedAlpha: true })
    this.canvas.addEventListener('webglcontextlost', event => event.preventDefault())
    this.canvas.addEventListener('webglcontextrestored', () => {
      Track.forgetBuffers()
      this.prepare()
    })
    this.prepare()
  }

  prepare() {
    const { gl } = this
    const program = gl.createProgram()
    for (const [kind, text] of [[gl.VERTEX_SHADER, VERTEX], [gl.FRAGMENT_SHADER, FRAGMENT]]) {
      const shader = gl.createShader(kind)
      gl.shaderSource(shader, text)
      gl.compileShader(shader)
      if (!gl.getShaderParameter(shader, gl.COMPILE_STATUS) && !gl.isContextLost()) throw new Error(gl.getShaderInfoLog(shader))
      gl.attachShader(program, shader)
    }
    gl.linkProgram(program)
    this.program = program
    this.at = Object.fromEntries(['shift', 'screen', 'span', 'scale', 'radius', 'colors', 'alpha'].map(name => [name, gl.getUniformLocation(program, name)]))
    gl.enable(gl.BLEND)
    this.blank = false
  }

  paint() {
    const { gl, view, at } = this
    if (this.blank && !this.shown.length) return
    gl.viewport(0, 0, gl.drawingBufferWidth, gl.drawingBufferHeight)
    gl.clearColor(0, 0, 0, 0)
    gl.clear(gl.COLOR_BUFFER_BIT)
    this.blank = !this.shown.length
    if (this.blank) return

    const ratio = devicePixelRatio
    const middle = latOf(view.fromScreen({ x: 0, y: view.height / 2 }).y)
    gl.useProgram(this.program)
    gl.uniform2f(at.screen, view.width * ratio, view.height * ratio)
    gl.uniform1f(at.scale, view.scale * ratio)
    gl.uniform1f(at.radius, (Math.max(LEAST, (METERS / metersAt(middle)) * view.scale) * ratio) / 2)
    // Бледные рисуем первыми и так, чтобы стыки кусков не темнели.
    this.paintAll(this.shown.filter(line => line.pale), PALE, gl.MAX)
    this.paintAll(this.shown.filter(line => !line.pale), 1, gl.FUNC_ADD)
  }

  paintAll(lines, alpha, blending) {
    const { gl, view, at } = this
    gl.blendEquation(blending)
    gl.blendFunc(gl.ONE, gl.ONE_MINUS_SRC_ALPHA)
    gl.uniform1f(at.alpha, alpha)
    for (const { track, color, from = 0, to = Infinity } of lines) {
      const first = Math.max(0, track.indexAt(from))
      const last = Math.min(track.count - 1, track.indexAt(to) + 1)
      if (last <= first) continue
      const origin = view.toScreen(track.origin)
      gl.uniform2f(at.shift, origin.x * devicePixelRatio, origin.y * devicePixelRatio)
      gl.uniform2f(at.span, from, Math.min(to, 1e9))
      gl.uniform3fv(at.colors, forCard(color))
      track.bind(gl, first)
      gl.drawArraysInstanced(gl.TRIANGLE_STRIP, 0, 4, last - first)
    }
  }
}
