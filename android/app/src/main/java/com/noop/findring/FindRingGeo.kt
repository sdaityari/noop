package com.noop.findring

import java.util.Locale

/**
 * Builds the `geo:` URI used by "Open in Maps". Pure (no android.net.Uri) so it is unit-testable on the JVM.
 * Coordinates only: no label and no address, so nothing beyond the point itself is handed to the maps app.
 * Locale.ROOT keeps the decimal separator a dot whatever the phone language is.
 */
fun buildGeoUri(latitude: Double, longitude: Double): String {
    val lat = String.format(Locale.ROOT, "%.6f", latitude)
    val lon = String.format(Locale.ROOT, "%.6f", longitude)
    return "geo:$lat,$lon?q=$lat,$lon"
}

/** Coordinates as shown on screen: five decimals is about a metre, which is beyond any phone fix's accuracy. */
fun formatCoordinate(value: Double): String = String.format(Locale.ROOT, "%.5f", value)
