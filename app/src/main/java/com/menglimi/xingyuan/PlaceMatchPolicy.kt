package com.menglimi.xingyuan

internal enum class PlaceBoundaryState { INSIDE, OUTSIDE, UNCERTAIN }

internal object PlaceMatchPolicy {
    const val REQUIRED_CONFIRMATIONS = 2

    fun boundaryState(
        distanceMeters: Double,
        radiusMeters: Double,
        accuracyMeters: Float,
    ): PlaceBoundaryState {
        val accuracy = accuracyMeters.coerceAtLeast(0f).toDouble()
        return when {
            distanceMeters + accuracy <= radiusMeters -> PlaceBoundaryState.INSIDE
            distanceMeters - accuracy > radiusMeters -> PlaceBoundaryState.OUTSIDE
            else -> PlaceBoundaryState.UNCERTAIN
        }
    }
}
