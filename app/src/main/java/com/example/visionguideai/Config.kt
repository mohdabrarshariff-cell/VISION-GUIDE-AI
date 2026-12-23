package com.example.visionguideai

/** All tunable numbers in one place. Adjust these after testing with real notes and real walls. */
object Config {
    const val FRAME_MAX_SIDE = 640
    const val GUIDE_INTERVAL_MS = 300L
    const val OBJECT_INTERVAL_MS = 700L
    const val TEXT_INTERVAL_MS = 700L

    // Wall heuristic: a zone is "blocked" when it is almost completely flat (no texture)
    const val FLAT_GRADIENT = 6
    const val WALL_FLAT_FRACTION = 0.80f
    const val WALL_MEAN_GRADIENT = 9f
    const val MIN_BRIGHTNESS = 35f

    // Object is an obstacle when its box fills a large part of the frame
    const val CLOSE_BOX_HEIGHT = 0.45f
    const val CLOSE_BOX_AREA = 0.22f

    // Person distance from face width
    const val FACE_WIDTH_METERS = 0.16f
    const val CAMERA_HFOV_DEG = 65.0
    const val PERSON_MAX_DISTANCE_M = 4.5f

    // Speech
    const val MIN_GAP_MS = 2500L
    const val INFO_SAME_GAP_MS = 8000L
    const val ALERT_SAME_GAP_MS = 4000L

    // Currency
    const val CURRENCY_WINDOW = 6
    const val CURRENCY_DECIDE_SCORE = 4
    const val CURRENCY_TEXT_MIN = 3
}
