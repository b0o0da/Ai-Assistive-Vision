package avn.app.vision

/**
 * WS05-10 (AVN-11): the one list of labels the tracker, the event builder and the band thresholds
 * treat as a vehicle. It must include what the **real** detector emits: `detector.json` maps every
 * COCO vehicle class to the display label `transportation` (DetectorConfig.classMap), while fakes
 * and fixtures still use `car`, `bus`, ... Before this list, `transportation` tracks were never
 * flagged as approaching and fell back to the default distance bands.
 * Mirrors `EngineConfig.VEHICLE_LABELS` in `:engine`.
 */
object VehicleLabels {
    val ALL: Set<String> =
        setOf("transportation", "vehicle", "car", "truck", "bus", "motorcycle", "motorbike", "bicycle")

    fun isVehicle(label: String): Boolean = label.trim().lowercase() in ALL
}
