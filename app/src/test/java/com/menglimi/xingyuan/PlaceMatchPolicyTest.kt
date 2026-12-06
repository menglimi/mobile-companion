package com.menglimi.xingyuan

import org.junit.Assert.assertEquals
import org.junit.Test

class PlaceMatchPolicyTest {
    @Test
    fun accuracyMustFitInsideRadiusForCertainMatch() {
        assertEquals(PlaceBoundaryState.INSIDE, PlaceMatchPolicy.boundaryState(40.0, 150.0, 20f))
        assertEquals(PlaceBoundaryState.UNCERTAIN, PlaceMatchPolicy.boundaryState(140.0, 150.0, 30f))
        assertEquals(PlaceBoundaryState.OUTSIDE, PlaceMatchPolicy.boundaryState(220.0, 150.0, 20f))
    }
}
