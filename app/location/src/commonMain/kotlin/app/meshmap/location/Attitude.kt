package app.meshmap.location

/**
 * Переводит положение iPhone в вид, который понимает [app.meshmap.geo.Pose].
 *
 * [attitude]: матрица CoreMotion 3×3 по строкам. Строка говорит, куда смотрит одна ось телефона (вправо,
 * вверх по экрану, из экрана), а столбцы у неё север, запад и верх. Нужно наоборот: строки
 * восток, север и верх, столбцы оси телефона.
 */
internal fun eastNorthUp(attitude: DoubleArray): FloatArray {
    fun axes(column: Int, sign: Int) = List(3) { axis -> (sign * attitude[3 * axis + column]).toFloat() }
    return (axes(WEST, -1) + axes(NORTH, 1) + axes(UP, 1)).toFloatArray()
}

private const val NORTH = 0
private const val WEST = 1
private const val UP = 2
