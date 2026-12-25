package com.webmodel.bridge.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/**
 * Hand-drawn 24dp stroke icons (the material-icons artifacts are no longer
 * published with Compose Multiplatform 1.13, so we ship our own small set).
 */
object AppIcons {

    /** Bridge glyph — the app identity (deck + arch + supports). */
    val Bridge: ImageVector by lazy {
        icon("bridge") {
            moveTo(3f, 11.5f)
            lineTo(21f, 11.5f) // deck
            moveTo(4.5f, 11.5f)
            curveTo(7f, 3.5f, 17f, 3.5f, 19.5f, 11.5f) // arch
            moveTo(7f, 11.5f)
            lineTo(7f, 15f)
            moveTo(17f, 11.5f)
            lineTo(17f, 15f) // supports
            moveTo(3f, 18.5f)
            lineTo(9f, 18.5f)
            moveTo(15f, 18.5f)
            lineTo(21f, 18.5f) // water
        }
    }

    /** Providers — list rows with leading dots. */
    val List: ImageVector by lazy {
        icon("list") {
            moveTo(9f, 6f)
            lineTo(20f, 6f)
            moveTo(9f, 12f)
            lineTo(20f, 12f)
            moveTo(9f, 18f)
            lineTo(20f, 18f)
            moveTo(4.5f, 6f)
            lineTo(4.6f, 6f) // dot (round cap)
            moveTo(4.5f, 12f)
            lineTo(4.6f, 12f)
            moveTo(4.5f, 18f)
            lineTo(4.6f, 18f)
        }
    }

    /** Models — star. */
    val Star: ImageVector by lazy {
        filledIcon("star") {
            moveTo(12f, 2.6f)
            lineTo(14.7f, 8.4f)
            lineTo(21f, 9.2f)
            lineTo(16.4f, 13.6f)
            lineTo(17.6f, 20f)
            lineTo(12f, 16.9f)
            lineTo(6.4f, 20f)
            lineTo(7.6f, 13.6f)
            lineTo(3f, 9.2f)
            lineTo(9.3f, 8.4f)
            close()
        }
    }

    /** Metrics — bar chart. */
    val Chart: ImageVector by lazy {
        icon("chart") {
            moveTo(5f, 20f)
            lineTo(5f, 12f)
            moveTo(12f, 20f)
            lineTo(12f, 4f)
            moveTo(19f, 20f)
            lineTo(19f, 9f)
            moveTo(3f, 20f)
            lineTo(21f, 20f)
        }
    }

    /** Settings — sliders. */
    val Sliders: ImageVector by lazy {
        icon("sliders") {
            moveTo(4f, 7f)
            lineTo(20f, 7f)
            moveTo(4f, 12f)
            lineTo(20f, 12f)
            moveTo(4f, 17f)
            lineTo(20f, 17f)
        }
    }

    val Add: ImageVector by lazy {
        icon("add") {
            moveTo(12f, 5f)
            lineTo(12f, 19f)
            moveTo(5f, 12f)
            lineTo(19f, 12f)
        }
    }

    val Edit: ImageVector by lazy {
        icon("edit") {
            moveTo(4f, 20f)
            lineTo(6.5f, 13f)
            lineTo(16.5f, 3f)
            lineTo(21f, 7.5f)
            lineTo(11f, 17.5f)
            close()
            moveTo(6.5f, 13f)
            lineTo(11f, 17.5f)
        }
    }

    /** Accounts — person. */
    val Person: ImageVector by lazy {
        icon("person") {
            moveTo(12f, 4.5f)
            curveTo(14f, 4.5f, 15.4f, 6f, 15.4f, 8f)
            curveTo(15.4f, 10f, 14f, 11.5f, 12f, 11.5f)
            curveTo(10f, 11.5f, 8.6f, 10f, 8.6f, 8f)
            curveTo(8.6f, 6f, 10f, 4.5f, 12f, 4.5f)
            moveTo(5f, 19.5f)
            curveTo(5f, 15.9f, 8.1f, 14f, 12f, 14f)
            curveTo(15.9f, 14f, 19f, 15.9f, 19f, 19.5f)
        }
    }

    /** Embedded browser — globe. */
    val Globe: ImageVector by lazy {
        icon("globe") {
            moveTo(12f, 3.5f)
            curveTo(16.1f, 3.5f, 19.4f, 6.9f, 19.4f, 11f)
            curveTo(19.4f, 15.1f, 16.1f, 18.5f, 12f, 18.5f)
            curveTo(7.9f, 18.5f, 4.6f, 15.1f, 4.6f, 11f)
            curveTo(4.6f, 6.9f, 7.9f, 3.5f, 12f, 3.5f)
            moveTo(4.6f, 11f)
            lineTo(19.4f, 11f)
            moveTo(12f, 3.5f)
            curveTo(10f, 5.5f, 9.2f, 8f, 9.2f, 11f)
            curveTo(9.2f, 14f, 10f, 16.5f, 12f, 18.5f)
            moveTo(12f, 3.5f)
            curveTo(14f, 5.5f, 14.8f, 8f, 14.8f, 11f)
            curveTo(14.8f, 14f, 14f, 16.5f, 12f, 18.5f)
        }
    }

    val Delete: ImageVector by lazy {
        icon("delete") {
            moveTo(5f, 7f)
            lineTo(19f, 7f)
            moveTo(9f, 7f)
            lineTo(9f, 4.5f)
            lineTo(15f, 4.5f)
            lineTo(15f, 7f)
            moveTo(7f, 7f)
            lineTo(8.2f, 19.5f)
            lineTo(15.8f, 19.5f)
            lineTo(17f, 7f)
        }
    }

    private fun icon(
        name: String,
        stroke: Float = 2.1f,
        block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )
        .apply {
            path(
                stroke = androidx.compose.ui.graphics.SolidColor(Color.White),
                strokeLineWidth = stroke,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
                pathBuilder = block,
            )
        }
        .build()

    private fun filledIcon(
        name: String,
        block: androidx.compose.ui.graphics.vector.PathBuilder.() -> Unit,
    ): ImageVector = ImageVector.Builder(
        name = name,
        defaultWidth = 24.dp,
        defaultHeight = 24.dp,
        viewportWidth = 24f,
        viewportHeight = 24f,
    )
        .apply {
            path(fill = androidx.compose.ui.graphics.SolidColor(Color.White), pathBuilder = block)
        }
        .build()
}
