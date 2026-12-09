package com.crudocam.pipeline

import kotlin.math.abs

class Matrix3(
    values: DoubleArray,
) {
    val values: DoubleArray = values.copyOf()

    init {
        require(values.size == 9)
        require(values.all(Double::isFinite))
    }

    fun determinant(): Double {
        val m = values
        return m[0] * (m[4] * m[8] - m[5] * m[7]) -
            m[1] * (m[3] * m[8] - m[5] * m[6]) +
            m[2] * (m[3] * m[7] - m[4] * m[6])
    }

    fun inverse(): Matrix3 {
        val m = values
        val determinant = determinant()
        require(abs(determinant) > SINGULAR_EPSILON) { "Matrix is singular" }

        return Matrix3(
            doubleArrayOf(
                m[4] * m[8] - m[5] * m[7],
                m[2] * m[7] - m[1] * m[8],
                m[1] * m[5] - m[2] * m[4],
                m[5] * m[6] - m[3] * m[8],
                m[0] * m[8] - m[2] * m[6],
                m[2] * m[3] - m[0] * m[5],
                m[3] * m[7] - m[4] * m[6],
                m[1] * m[6] - m[0] * m[7],
                m[0] * m[4] - m[1] * m[3],
            ).map { it / determinant }.toDoubleArray(),
        )
    }

    operator fun times(other: Matrix3): Matrix3 {
        val result = DoubleArray(9)
        for (row in 0..2) {
            for (column in 0..2) {
                result[row * 3 + column] = (0..2).sumOf { index ->
                    values[row * 3 + index] * other.values[index * 3 + column]
                }
            }
        }
        return Matrix3(result)
    }

    operator fun times(vector: DoubleArray): DoubleArray {
        require(vector.size == 3)
        return DoubleArray(3) { row ->
            values[row * 3] * vector[0] +
                values[row * 3 + 1] * vector[1] +
                values[row * 3 + 2] * vector[2]
        }
    }

    fun interpolate(other: Matrix3, weight: Double): Matrix3 {
        require(weight in 0.0..1.0)
        return Matrix3(
            DoubleArray(9) { index ->
                values[index] * (1.0 - weight) + other.values[index] * weight
            },
        )
    }

    companion object {
        private const val SINGULAR_EPSILON = 1e-10
    }
}

