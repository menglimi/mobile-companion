package com.menglimi.xingyuan

import android.content.Context
import android.location.Location
import org.json.JSONArray
import org.json.JSONObject

data class PlaceRecord(
    val id: String,
    val name: String,
    val kind: String,
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int,
    val aliases: List<String> = emptyList(),
    val parentName: String = "",
)

data class LocationSnapshot(
    val latitude: Double,
    val longitude: Double,
    val accuracyMeters: Float,
    val capturedAt: Long,
    val speedMetersPerSecond: Float = 0f,
    val bearing: Float = 0f,
)

class PlaceStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    init {
        if (!prefs.getBoolean(KEY_OBJECTIVE_LOCATION_MIGRATED, false)) {
            prefs.edit()
                .remove(KEY_SELECTED_NAME)
                .remove(KEY_SELECTED_SCENE)
                .remove(KEY_CUSTOM_SCENE_NAME)
                .putBoolean(KEY_OBJECTIVE_LOCATION_MIGRATED, true)
                .apply()
        }
    }

    /**
     * 地点显示距离上限（米）：距离超过该值的已保存地点不参与雷达图与距离列表。
     * 0 表示不限制，这是升级前的既有行为，默认保持不动。
     */
    fun visibleRadiusMeters(): Int {
        val stored = prefs.getInt(KEY_VISIBLE_RADIUS_METERS, VISIBLE_RADIUS_UNLIMITED)
        return if (stored == VISIBLE_RADIUS_UNLIMITED) {
            stored
        } else {
            stored.coerceIn(VISIBLE_RADIUS_MIN, VISIBLE_RADIUS_MAX)
        }
    }

    fun saveVisibleRadiusMeters(meters: Int) {
        val normalized = if (meters <= 0) {
            VISIBLE_RADIUS_UNLIMITED
        } else {
            meters.coerceIn(VISIBLE_RADIUS_MIN, VISIBLE_RADIUS_MAX)
        }
        prefs.edit().putInt(KEY_VISIBLE_RADIUS_METERS, normalized).apply()
    }

    fun places(): MutableList<PlaceRecord> {
        val values = runCatching { JSONArray(prefs.stringCompat(KEY_PLACES, "[]")) }.getOrNull()
            ?: return mutableListOf()
        return MutableList(values.length()) { index ->
            val item = values.optJSONObject(index)
            PlaceRecord(
                item?.optString("id").orEmpty(),
                item?.optString("name").orEmpty(),
                item?.optString("kind").orEmpty(),
                item?.optDouble("latitude") ?: 0.0,
                item?.optDouble("longitude") ?: 0.0,
                item?.optInt("radius_m", 150) ?: 150,
                buildList {
                    val aliases = item?.optJSONArray("aliases")
                    if (aliases != null) for (aliasIndex in 0 until aliases.length()) {
                        aliases.optString(aliasIndex).trim().take(40).takeIf { it.isNotBlank() }?.let(::add)
                    }
                }.distinct().take(8),
                item?.optString("parent_name").orEmpty().trim().take(40),
            )
        }.filter { it.id.isNotBlank() && it.name.isNotBlank() }.toMutableList()
    }

    fun save(values: List<PlaceRecord>) {
        val serialized = JSONArray()
        values.takeLast(MAX_PLACES).forEach { place ->
            serialized.put(
                JSONObject()
                    .put("id", place.id)
                    .put("name", place.name)
                    .put("kind", place.kind)
                    .put("latitude", place.latitude)
                    .put("longitude", place.longitude)
                    .put("radius_m", place.radiusMeters)
                    .put("aliases", JSONArray(place.aliases.distinct().take(8)))
                    .put("parent_name", place.parentName),
            )
        }
        prefs.edit().putString(KEY_PLACES, serialized.toString()).apply()
    }

    fun saveLastLocation(
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        capturedAt: Long,
        speedMetersPerSecond: Float = 0f,
        bearing: Float = 0f,
    ) {
        prefs.edit()
            .putLong(KEY_LAST_LOCATION_AT, capturedAt)
            .putFloat(KEY_LAST_LOCATION_ACCURACY, accuracyMeters)
            .putFloat(KEY_LAST_LOCATION_SPEED, speedMetersPerSecond.coerceAtLeast(0f))
            .putFloat(KEY_LAST_LOCATION_BEARING, bearing)
            .putString(KEY_LAST_LOCATION_LATITUDE, latitude.toString())
            .putString(KEY_LAST_LOCATION_LONGITUDE, longitude.toString())
            .apply()
    }

    fun lastLocation(): LocationSnapshot? {
        val capturedAt = prefs.getLong(KEY_LAST_LOCATION_AT, 0L)
        val latitude = prefs.stringCompat(KEY_LAST_LOCATION_LATITUDE).toDoubleOrNull()
        val longitude = prefs.stringCompat(KEY_LAST_LOCATION_LONGITUDE).toDoubleOrNull()
        val age = System.currentTimeMillis() - capturedAt
        if (capturedAt <= 0L || age !in 0..MAX_LOCATION_SNAPSHOT_AGE_MS || latitude == null || longitude == null) {
            clearLastLocation()
            return null
        }
        return LocationSnapshot(
            latitude = latitude,
            longitude = longitude,
            accuracyMeters = prefs.getFloat(KEY_LAST_LOCATION_ACCURACY, 0f),
            capturedAt = capturedAt,
            speedMetersPerSecond = prefs.getFloat(KEY_LAST_LOCATION_SPEED, 0f),
            bearing = prefs.getFloat(KEY_LAST_LOCATION_BEARING, 0f),
        )
    }

    fun clearLastLocation() {
        prefs.edit()
            .remove(KEY_LAST_LOCATION_AT)
            .remove(KEY_LAST_LOCATION_ACCURACY)
            .remove(KEY_LAST_LOCATION_SPEED)
            .remove(KEY_LAST_LOCATION_BEARING)
            .remove(KEY_LAST_LOCATION_LATITUDE)
            .remove(KEY_LAST_LOCATION_LONGITUDE)
            .apply()
    }

    /**
     * Persists the daily path and emits enter/leave events for both foreground
     * activity updates and the continuous sharing service.
     */
    fun recordTimelineSample(location: Location, now: Long = System.currentTimeMillis()) {
        val day = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
            .format(java.util.Date(now))
        val storedDay = prefs.stringCompat(KEY_TIMELINE_DAY)
        val samples = if (storedDay == day) {
            runCatching { JSONArray(prefs.stringCompat(KEY_TIMELINE_POINTS, "[]")) }.getOrNull()
                ?: JSONArray()
        } else JSONArray()
        val previous = samples.optJSONObject(samples.length() - 1)
        val distance = previous?.let {
            distanceMeters(it.optDouble("lat"), it.optDouble("lon"), location.latitude, location.longitude)
        } ?: Double.MAX_VALUE
        val elapsed = previous?.let { now - it.optLong("at", 0L) } ?: Long.MAX_VALUE
        val derivedSpeed = when {
            location.hasSpeed() && location.speed.isFinite() -> location.speed.coerceAtLeast(0f)
            distance.isFinite() && elapsed in 500L..10 * 60 * 1000L ->
                (distance / (elapsed / 1000.0)).toFloat().coerceIn(0f, 100f)
            else -> 0f
        }
        prefs.edit().putFloat(KEY_LAST_LOCATION_SPEED, derivedSpeed).apply()
        val currentPlace = currentPlacePayload(location.latitude, location.longitude, location.accuracy)
        if (previous == null || distance >= 25.0 || elapsed >= 5 * 60 * 1000L) {
            samples.put(JSONObject().apply {
                put("lat", location.latitude)
                put("lon", location.longitude)
                put("at", now)
                put("speed_mps", derivedSpeed)
                currentPlace?.let { put("place", it) }
            })
        }
        while (samples.length() > 48) samples.remove(0)

        val events = if (storedDay == day) {
            runCatching { JSONArray(prefs.stringCompat(KEY_TIMELINE_EVENTS, "[]")) }.getOrNull()
                ?: JSONArray()
        } else JSONArray()
        val previousId = if (storedDay == day) prefs.stringCompat(KEY_ACTIVE_PLACE_ID) else ""
        val currentId = run {
            val rawId = currentPlace?.optString("id").orEmpty()
            val confidence = currentPlace?.optString("confidence").orEmpty()
            when {
                currentPlace?.optBoolean("matched", false) == true && rawId.isNotBlank() -> rawId
                confidence == "departure_confirming" && rawId == previousId -> previousId
                confidence == "boundary_uncertain" && rawId == previousId -> previousId
                else -> ""
            }
        }
        if (currentId != previousId) {
            val previousPlace = places().firstOrNull { it.id == previousId }
            val previousName = previousPlace?.name.orEmpty().ifBlank { "范围外" }
            val currentName = currentPlace?.optString("name").orEmpty().ifBlank { "范围外" }
            if (previousId.isNotBlank()) {
                events.put(JSONObject()
                    .put("place", previousName)
                    .put("kind", "departure")
                    .put("at", now)
                    .put("event", "离开")
                    .put("target", currentName))
            }
            if (currentId.isNotBlank()) {
                events.put(JSONObject()
                    .put("place", currentName)
                    .put("kind", currentPlace?.optString("kind").orEmpty())
                    .put("at", now)
                    .put("event", "进入")
                    .put("source", previousName))
            }
            while (events.length() > 12) events.remove(0)
        }
        prefs.edit()
            .putString(KEY_TIMELINE_DAY, day)
            .putString(KEY_TIMELINE_POINTS, samples.toString())
            .putString(KEY_TIMELINE_EVENTS, events.toString())
            .putString(KEY_ACTIVE_PLACE_ID, currentId)
            .apply()
    }

    fun locationLabel(): String {
        val note = prefs.stringCompat("custom_note").trim().take(120)
        return note.takeIf { it.isNotBlank() }?.let { "活动备注：$it" }.orEmpty()
    }

    fun currentPlacePayload(
        latitude: Double,
        longitude: Double,
        accuracyMeters: Float,
        updateStability: Boolean = true,
    ): JSONObject? {
        val allPlaces = places()
        val nearest = allPlaces
            .map { place -> place to distanceMeters(latitude, longitude, place.latitude, place.longitude) }
            .minByOrNull { it.second }
            ?: return null
        val place = nearest.first
        val distance = nearest.second
        val boundary = PlaceMatchPolicy.boundaryState(distance, place.radiusMeters.toDouble(), accuracyMeters)
        val stableId = prefs.stringCompat(KEY_STABLE_PLACE_ID)
        var candidateId = prefs.stringCompat(KEY_CANDIDATE_PLACE_ID)
        var candidateCount = prefs.intCompat(KEY_CANDIDATE_COUNT)
        var outsideCount = prefs.intCompat(KEY_OUTSIDE_COUNT)

        if (updateStability && boundary == PlaceBoundaryState.INSIDE) {
            outsideCount = 0
            if (stableId != place.id) {
                if (candidateId == place.id) candidateCount += 1 else {
                    candidateId = place.id
                    candidateCount = 1
                }
                if (candidateCount >= PlaceMatchPolicy.REQUIRED_CONFIRMATIONS) {
                    prefs.edit().putString(KEY_STABLE_PLACE_ID, place.id).apply()
                }
            } else {
                candidateId = ""
                candidateCount = 0
            }
        } else if (updateStability && boundary == PlaceBoundaryState.OUTSIDE) {
            candidateId = ""
            candidateCount = 0
            outsideCount += 1
            if (outsideCount >= PlaceMatchPolicy.REQUIRED_CONFIRMATIONS) {
                prefs.edit().remove(KEY_STABLE_PLACE_ID).apply()
            }
        }
        if (updateStability) {
            prefs.edit()
                .putString(KEY_CANDIDATE_PLACE_ID, candidateId)
                .putInt(KEY_CANDIDATE_COUNT, candidateCount)
                .putInt(KEY_OUTSIDE_COUNT, outsideCount)
                .apply()
        }

        val resolvedStableId = prefs.stringCompat(KEY_STABLE_PLACE_ID)
        val stablePlace = allPlaces.firstOrNull { it.id == resolvedStableId }
        val retainedStable = boundary == PlaceBoundaryState.UNCERTAIN && stablePlace != null
        val pendingDeparture = boundary == PlaceBoundaryState.OUTSIDE && stablePlace != null && outsideCount < PlaceMatchPolicy.REQUIRED_CONFIRMATIONS
        val reportedPlace = when {
            resolvedStableId == place.id && boundary != PlaceBoundaryState.OUTSIDE -> place
            retainedStable || pendingDeparture -> stablePlace
            else -> place
        } ?: place
        val confirmedInside = resolvedStableId == place.id && boundary == PlaceBoundaryState.INSIDE
        val matchedDistance = reportedPlace.let {
            distanceMeters(latitude, longitude, it.latitude, it.longitude)
        }
        val confidence = when {
            confirmedInside -> "confirmed"
            retainedStable -> "boundary_uncertain"
            pendingDeparture -> "departure_confirming"
            boundary == PlaceBoundaryState.INSIDE -> "confirming"
            boundary == PlaceBoundaryState.UNCERTAIN -> "uncertain"
            else -> "outside"
        }
        return JSONObject()
            .put("id", reportedPlace.id)
            .put("matched", confirmedInside)
            .put("name", reportedPlace.name)
            .put("kind", reportedPlace.kind)
            .put("distance_m", matchedDistance)
            .put("radius_m", reportedPlace.radiusMeters)
            .put("confidence", confidence)
            .put("aliases", JSONArray(reportedPlace.aliases))
            .put("parent_name", reportedPlace.parentName)
    }

    private fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val output = FloatArray(1)
        Location.distanceBetween(lat1, lon1, lat2, lon2, output)
        return output[0].toDouble()
    }

    companion object {
        private const val PREFS = "location_scenes"
        private const val KEY_PLACES = "saved_places"
        private const val KEY_SELECTED_NAME = "selected_place_name"
        private const val KEY_SELECTED_SCENE = "selected_scene"
        private const val KEY_CUSTOM_SCENE_NAME = "custom_name"
        private const val KEY_OBJECTIVE_LOCATION_MIGRATED = "objective_location_migrated"
        private const val KEY_LAST_LOCATION_AT = "last_location_at"
        private const val KEY_LAST_LOCATION_ACCURACY = "last_location_accuracy"
        private const val KEY_LAST_LOCATION_SPEED = "last_location_speed"
        private const val KEY_LAST_LOCATION_BEARING = "last_location_bearing"
        private const val KEY_LAST_LOCATION_LATITUDE = "last_location_latitude"
        private const val KEY_LAST_LOCATION_LONGITUDE = "last_location_longitude"
        private const val KEY_STABLE_PLACE_ID = "stable_place_id"
        private const val KEY_CANDIDATE_PLACE_ID = "candidate_place_id"
        private const val KEY_CANDIDATE_COUNT = "candidate_count"
        private const val KEY_OUTSIDE_COUNT = "outside_count"
        private const val KEY_TIMELINE_DAY = "timeline_day"
        private const val KEY_TIMELINE_POINTS = "timeline_points"
        private const val KEY_TIMELINE_EVENTS = "timeline_events"
        private const val KEY_ACTIVE_PLACE_ID = "timeline_active_place_id"
        private const val KEY_VISIBLE_RADIUS_METERS = "visible_radius_meters"
        private const val MAX_LOCATION_SNAPSHOT_AGE_MS = 15 * 60 * 1000L
        const val MAX_PLACES = 12

        /** 地点显示距离上限的允许区间；0 表示不限制。 */
        const val VISIBLE_RADIUS_UNLIMITED = 0
        const val VISIBLE_RADIUS_MIN = 200
        const val VISIBLE_RADIUS_MAX = 200_000
    }
}
