package com.pomocard.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The app's own line icons, drawn on a 24 grid with one stroke weight. */
object Icons {
    val Home = icon("Home", "M4 11l8-7 8 7v9H4z")
    val Decks = icon("Decks", "M4 8h11v12H4zM8 4h12v12")
    val Settings = icon(
        "Settings",
        "M4 7h9M19 7h1M4 17h1M11 17h9M13.4 7a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0-5.2 0M5.4 17a2.6 2.6 0 1 0 5.2 0a2.6 2.6 0 1 0-5.2 0",
    )
    val Back = icon("Back", "M15 5l-7 7 7 7")
    val Close = icon("Close", "M6 6l12 12M18 6L6 18")
    val Add = icon("Add", "M12 5v14M5 12h14")
    val Edit = icon("Edit", "M5 19l1-4L16 5l3 3L9 18z")
    val Delete = icon("Delete", "M5 7h14M10 4h4M7 7l1 13h8l1-13")
    val Create = icon("Create", "M12 5v14M5 12h14")
    val File = icon("File", "M6 3h8l5 5v13H6zM14 3v5h5M9 13h7M9 17h5")
    val Drag = icon("Drag", "M5 9h14M5 15h14")
    val Stats = icon("Stats", "M5 20v-7M12 20V5M19 20v-10")
    val Pause = icon("Pause", "M9 6v12M15 6v12")
    val Play = icon("Play", "M8 5l11 7-11 7z")
    val Check = icon("Check", "M5 12.5l4.5 4.5L19 7.5")

    private fun icon(name: String, path: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f).addPath(
        pathData = addPathNodes(path),
        stroke = SolidColor(Color.Black),
        strokeLineWidth = 2f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()
}
