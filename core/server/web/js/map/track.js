// Точки одного игрока по порядку времени. Растёт по мере того, как приходят новые.

/** Между этими точками связи не было. */
export const GAP = 255
export const KINDS = { alive: 0, wounded: 1, dead: 2 }

const FIELDS = 4

export class Track {
  static all = new Set()

  /** Видеокарта потеряла память, всё надо отдать ей заново. */
  static forgetBuffers() {
    Track.all.forEach(track => (track.buffers = null))
  }

  /** `origin`: точка плоскости, от которой считаются места. Рядом с ней хватает точности коротких чисел. */
  constructor(origin, room = 64) {
    this.origin = origin
    this.count = 0
    this.x = new Float32Array(room)
    this.y = new Float32Array(room)
    this.time = new Float32Array(room)
    /** Состояние на куске от этой точки до следующей или `GAP`. */
    this.kind = new Uint8Array(room).fill(GAP)
    this.uploaded = 0
    this.buffers = null
    Track.all.add(this)
  }

  /** `kind`: как раскрасить кусок, который пришёл в эту точку. */
  add(x, y, time, kind) {
    const at = this.count
    if (at === this.x.length) this.grow()
    this.x[at] = x - this.origin.x
    this.y[at] = y - this.origin.y
    this.time[at] = time
    if (at > 0) this.kind[at - 1] = kind
    this.kind[at] = GAP
    this.uploaded = Math.min(this.uploaded, Math.max(0, at - 1))
    this.count++
  }

  grow() {
    for (const name of ['x', 'y', 'time', 'kind']) {
      const old = this[name]
      this[name] = new old.constructor(old.length * 2)
      this[name].set(old)
    }
    this.free()
  }

  /** Номер последней точки не позже `time`. −1, если таких нет. */
  indexAt(time) {
    if (!this.count || time < this.time[0]) return -1
    if (time >= this.time[this.count - 1]) return this.count - 1
    let [low, high] = [0, this.count - 1]
    while (high - low > 1) {
      const middle = (low + high) >> 1
      if (this.time[middle] <= time) low = middle
      else high = middle
    }
    return low
  }

  /** Место точки на плоскости. */
  place(at) {
    return { x: this.x[at] + this.origin.x, y: this.y[at] + this.origin.y }
  }

  upload(gl) {
    if (!this.buffers) {
      this.gl = gl
      this.buffers = { points: gl.createBuffer(), kinds: gl.createBuffer() }
      gl.bindBuffer(gl.ARRAY_BUFFER, this.buffers.points)
      gl.bufferData(gl.ARRAY_BUFFER, this.x.length * FIELDS * 4, gl.DYNAMIC_DRAW)
      gl.bindBuffer(gl.ARRAY_BUFFER, this.buffers.kinds)
      gl.bufferData(gl.ARRAY_BUFFER, this.kind.length, gl.DYNAMIC_DRAW)
      this.uploaded = 0
    }
    if (this.uploaded === this.count) return
    const fresh = new Float32Array((this.count - this.uploaded) * FIELDS)
    for (let at = this.uploaded, to = 0; at < this.count; at++, to += FIELDS) {
      fresh[to] = this.x[at]
      fresh[to + 1] = this.y[at]
      fresh[to + 2] = this.time[at]
    }
    gl.bindBuffer(gl.ARRAY_BUFFER, this.buffers.points)
    gl.bufferSubData(gl.ARRAY_BUFFER, this.uploaded * FIELDS * 4, fresh)
    gl.bindBuffer(gl.ARRAY_BUFFER, this.buffers.kinds)
    gl.bufferSubData(gl.ARRAY_BUFFER, this.uploaded, this.kind.subarray(this.uploaded, this.count))
    this.uploaded = this.count
  }

  /** Кусок это две соседние точки одного и того же массива. */
  bind(gl, first) {
    this.upload(gl)
    const step = FIELDS * 4
    const attribute = (index, size, offset) => {
      gl.enableVertexAttribArray(index)
      gl.vertexAttribPointer(index, size, gl.FLOAT, false, step, offset)
      gl.vertexAttribDivisor(index, 1)
    }
    gl.bindBuffer(gl.ARRAY_BUFFER, this.buffers.points)
    attribute(0, 2, first * step)
    attribute(1, 2, (first + 1) * step)
    attribute(2, 1, first * step + 8)
    attribute(3, 1, (first + 1) * step + 8)
    gl.bindBuffer(gl.ARRAY_BUFFER, this.buffers.kinds)
    gl.enableVertexAttribArray(4)
    gl.vertexAttribIPointer(4, 1, gl.UNSIGNED_BYTE, 1, first)
    gl.vertexAttribDivisor(4, 1)
  }

  free() {
    if (this.buffers) Object.values(this.buffers).forEach(buffer => this.gl.deleteBuffer(buffer))
    this.buffers = null
  }

  forget() {
    this.free()
    Track.all.delete(this)
  }
}
