/*
 * Copyright 2025 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 *
 * Path data copied unchanged from androidx.compose.material:material-icons-core / -extended 1.7.8 (Material Icons,
 * Apache-2.0) by scripts/gen-icons.py, so :ui does not need the 37 MB material-icons-extended artifact.
 */

package com.hazzatur.dosis.ui.icons

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.dp

/** The Material icons Dosis uses: `DosisIcons.Filled.Add` replaces `Icons.Filled.Add`. */
object DosisIcons {
    object Filled {
        val Add: ImageVector by lazy {
            materialIcon(name = "Filled.Add") {
                materialPath {
                    moveTo(19.0f, 13.0f)
                    horizontalLineToRelative(-6.0f)
                    verticalLineToRelative(6.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(-6.0f)
                    horizontalLineTo(5.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(6.0f)
                    verticalLineTo(5.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(6.0f)
                    horizontalLineToRelative(6.0f)
                    verticalLineToRelative(2.0f)
                    close()
                }
            }
        }

        val AddCircleOutline: ImageVector by lazy {
            materialIcon(name = "Filled.AddCircleOutline") {
                materialPath {
                    moveTo(13.0f, 7.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(4.0f)
                    lineTo(7.0f, 11.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(4.0f)
                    verticalLineToRelative(4.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(-4.0f)
                    horizontalLineToRelative(4.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(-4.0f)
                    lineTo(13.0f, 7.0f)
                    close()
                    moveTo(12.0f, 2.0f)
                    curveTo(6.48f, 2.0f, 2.0f, 6.48f, 2.0f, 12.0f)
                    reflectiveCurveToRelative(4.48f, 10.0f, 10.0f, 10.0f)
                    reflectiveCurveToRelative(10.0f, -4.48f, 10.0f, -10.0f)
                    reflectiveCurveTo(17.52f, 2.0f, 12.0f, 2.0f)
                    close()
                    moveTo(12.0f, 20.0f)
                    curveToRelative(-4.41f, 0.0f, -8.0f, -3.59f, -8.0f, -8.0f)
                    reflectiveCurveToRelative(3.59f, -8.0f, 8.0f, -8.0f)
                    reflectiveCurveToRelative(8.0f, 3.59f, 8.0f, 8.0f)
                    reflectiveCurveToRelative(-3.59f, 8.0f, -8.0f, 8.0f)
                    close()
                }
            }
        }

        val Alarm: ImageVector by lazy {
            materialIcon(name = "Filled.Alarm") {
                materialPath {
                    moveTo(22.0f, 5.72f)
                    lineToRelative(-4.6f, -3.86f)
                    lineToRelative(-1.29f, 1.53f)
                    lineToRelative(4.6f, 3.86f)
                    lineTo(22.0f, 5.72f)
                    close()
                    moveTo(7.88f, 3.39f)
                    lineTo(6.6f, 1.86f)
                    lineTo(2.0f, 5.71f)
                    lineToRelative(1.29f, 1.53f)
                    lineToRelative(4.59f, -3.85f)
                    close()
                    moveTo(12.5f, 8.0f)
                    lineTo(11.0f, 8.0f)
                    verticalLineToRelative(6.0f)
                    lineToRelative(4.75f, 2.85f)
                    lineToRelative(0.75f, -1.23f)
                    lineToRelative(-4.0f, -2.37f)
                    lineTo(12.5f, 8.0f)
                    close()
                    moveTo(12.0f, 4.0f)
                    curveToRelative(-4.97f, 0.0f, -9.0f, 4.03f, -9.0f, 9.0f)
                    reflectiveCurveToRelative(4.02f, 9.0f, 9.0f, 9.0f)
                    curveToRelative(4.97f, 0.0f, 9.0f, -4.03f, 9.0f, -9.0f)
                    reflectiveCurveToRelative(-4.03f, -9.0f, -9.0f, -9.0f)
                    close()
                    moveTo(12.0f, 20.0f)
                    curveToRelative(-3.87f, 0.0f, -7.0f, -3.13f, -7.0f, -7.0f)
                    reflectiveCurveToRelative(3.13f, -7.0f, 7.0f, -7.0f)
                    reflectiveCurveToRelative(7.0f, 3.13f, 7.0f, 7.0f)
                    reflectiveCurveToRelative(-3.13f, 7.0f, -7.0f, 7.0f)
                    close()
                }
            }
        }

        val AudioFile: ImageVector by lazy {
            materialIcon(name = "Filled.AudioFile") {
                materialPath {
                    moveTo(14.0f, 2.0f)
                    horizontalLineTo(6.0f)
                    curveTo(4.9f, 2.0f, 4.01f, 2.9f, 4.01f, 4.0f)
                    lineTo(4.0f, 20.0f)
                    curveToRelative(0.0f, 1.1f, 0.89f, 2.0f, 1.99f, 2.0f)
                    horizontalLineTo(18.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    verticalLineTo(8.0f)
                    lineTo(14.0f, 2.0f)
                    close()
                    moveTo(16.0f, 13.0f)
                    horizontalLineToRelative(-3.0f)
                    verticalLineToRelative(3.75f)
                    curveToRelative(0.0f, 1.24f, -1.01f, 2.25f, -2.25f, 2.25f)
                    reflectiveCurveTo(8.5f, 17.99f, 8.5f, 16.75f)
                    curveToRelative(0.0f, -1.24f, 1.01f, -2.25f, 2.25f, -2.25f)
                    curveToRelative(0.46f, 0.0f, 0.89f, 0.14f, 1.25f, 0.38f)
                    verticalLineTo(11.0f)
                    horizontalLineToRelative(4.0f)
                    verticalLineTo(13.0f)
                    close()
                    moveTo(13.0f, 9.0f)
                    verticalLineTo(3.5f)
                    lineTo(18.5f, 9.0f)
                    horizontalLineTo(13.0f)
                    close()
                }
            }
        }

        val BatteryAlert: ImageVector by lazy {
            materialIcon(name = "Filled.BatteryAlert") {
                materialPath {
                    moveTo(15.67f, 4.0f)
                    lineTo(14.0f, 4.0f)
                    lineTo(14.0f, 2.0f)
                    horizontalLineToRelative(-4.0f)
                    verticalLineToRelative(2.0f)
                    lineTo(8.33f, 4.0f)
                    curveTo(7.6f, 4.0f, 7.0f, 4.6f, 7.0f, 5.33f)
                    verticalLineToRelative(15.33f)
                    curveTo(7.0f, 21.4f, 7.6f, 22.0f, 8.33f, 22.0f)
                    horizontalLineToRelative(7.33f)
                    curveToRelative(0.74f, 0.0f, 1.34f, -0.6f, 1.34f, -1.33f)
                    lineTo(17.0f, 5.33f)
                    curveTo(17.0f, 4.6f, 16.4f, 4.0f, 15.67f, 4.0f)
                    close()
                    moveTo(13.0f, 18.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(2.0f)
                    close()
                    moveTo(13.0f, 14.0f)
                    horizontalLineToRelative(-2.0f)
                    lineTo(11.0f, 9.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(5.0f)
                    close()
                }
            }
        }

        val CalendarMonth: ImageVector by lazy {
            materialIcon(name = "Filled.CalendarMonth") {
                materialPath {
                    moveTo(19.0f, 4.0f)
                    horizontalLineToRelative(-1.0f)
                    verticalLineTo(2.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineTo(8.0f)
                    verticalLineTo(2.0f)
                    horizontalLineTo(6.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineTo(5.0f)
                    curveTo(3.89f, 4.0f, 3.01f, 4.9f, 3.01f, 6.0f)
                    lineTo(3.0f, 20.0f)
                    curveToRelative(0.0f, 1.1f, 0.89f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(14.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    verticalLineTo(6.0f)
                    curveTo(21.0f, 4.9f, 20.1f, 4.0f, 19.0f, 4.0f)
                    close()
                    moveTo(19.0f, 20.0f)
                    horizontalLineTo(5.0f)
                    verticalLineTo(10.0f)
                    horizontalLineToRelative(14.0f)
                    verticalLineTo(20.0f)
                    close()
                    moveTo(9.0f, 14.0f)
                    horizontalLineTo(7.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(14.0f)
                    close()
                    moveTo(13.0f, 14.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(14.0f)
                    close()
                    moveTo(17.0f, 14.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(14.0f)
                    close()
                    moveTo(9.0f, 18.0f)
                    horizontalLineTo(7.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(18.0f)
                    close()
                    moveTo(13.0f, 18.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(18.0f)
                    close()
                    moveTo(17.0f, 18.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineTo(18.0f)
                    close()
                }
            }
        }

        val Check: ImageVector by lazy {
            materialIcon(name = "Filled.Check") {
                materialPath {
                    moveTo(9.0f, 16.17f)
                    lineTo(4.83f, 12.0f)
                    lineToRelative(-1.42f, 1.41f)
                    lineTo(9.0f, 19.0f)
                    lineTo(21.0f, 7.0f)
                    lineToRelative(-1.41f, -1.41f)
                    close()
                }
            }
        }

        val CheckCircle: ImageVector by lazy {
            materialIcon(name = "Filled.CheckCircle") {
                materialPath {
                    moveTo(12.0f, 2.0f)
                    curveTo(6.48f, 2.0f, 2.0f, 6.48f, 2.0f, 12.0f)
                    reflectiveCurveToRelative(4.48f, 10.0f, 10.0f, 10.0f)
                    reflectiveCurveToRelative(10.0f, -4.48f, 10.0f, -10.0f)
                    reflectiveCurveTo(17.52f, 2.0f, 12.0f, 2.0f)
                    close()
                    moveTo(10.0f, 17.0f)
                    lineToRelative(-5.0f, -5.0f)
                    lineToRelative(1.41f, -1.41f)
                    lineTo(10.0f, 14.17f)
                    lineToRelative(7.59f, -7.59f)
                    lineTo(19.0f, 8.0f)
                    lineToRelative(-9.0f, 9.0f)
                    close()
                }
            }
        }

        val Close: ImageVector by lazy {
            materialIcon(name = "Filled.Close") {
                materialPath {
                    moveTo(19.0f, 6.41f)
                    lineTo(17.59f, 5.0f)
                    lineTo(12.0f, 10.59f)
                    lineTo(6.41f, 5.0f)
                    lineTo(5.0f, 6.41f)
                    lineTo(10.59f, 12.0f)
                    lineTo(5.0f, 17.59f)
                    lineTo(6.41f, 19.0f)
                    lineTo(12.0f, 13.41f)
                    lineTo(17.59f, 19.0f)
                    lineTo(19.0f, 17.59f)
                    lineTo(13.41f, 12.0f)
                    close()
                }
            }
        }

        val ContentPaste: ImageVector by lazy {
            materialIcon(name = "Filled.ContentPaste") {
                materialPath {
                    moveTo(19.0f, 2.0f)
                    horizontalLineToRelative(-4.18f)
                    curveTo(14.4f, 0.84f, 13.3f, 0.0f, 12.0f, 0.0f)
                    curveToRelative(-1.3f, 0.0f, -2.4f, 0.84f, -2.82f, 2.0f)
                    lineTo(5.0f, 2.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
                    verticalLineToRelative(16.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(14.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    lineTo(21.0f, 4.0f)
                    curveToRelative(0.0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                    close()
                    moveTo(12.0f, 2.0f)
                    curveToRelative(0.55f, 0.0f, 1.0f, 0.45f, 1.0f, 1.0f)
                    reflectiveCurveToRelative(-0.45f, 1.0f, -1.0f, 1.0f)
                    reflectiveCurveToRelative(-1.0f, -0.45f, -1.0f, -1.0f)
                    reflectiveCurveToRelative(0.45f, -1.0f, 1.0f, -1.0f)
                    close()
                    moveTo(19.0f, 20.0f)
                    lineTo(5.0f, 20.0f)
                    lineTo(5.0f, 4.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(3.0f)
                    horizontalLineToRelative(10.0f)
                    lineTo(17.0f, 4.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(16.0f)
                    close()
                }
            }
        }

        val Delete: ImageVector by lazy {
            materialIcon(name = "Filled.Delete") {
                materialPath {
                    moveTo(6.0f, 19.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(8.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    verticalLineTo(7.0f)
                    horizontalLineTo(6.0f)
                    verticalLineToRelative(12.0f)
                    close()
                    moveTo(19.0f, 4.0f)
                    horizontalLineToRelative(-3.5f)
                    lineToRelative(-1.0f, -1.0f)
                    horizontalLineToRelative(-5.0f)
                    lineToRelative(-1.0f, 1.0f)
                    horizontalLineTo(5.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(14.0f)
                    verticalLineTo(4.0f)
                    close()
                }
            }
        }

        val DoNotDisturbOn: ImageVector by lazy {
            materialIcon(name = "Filled.DoNotDisturbOn") {
                materialPath {
                    moveTo(12.0f, 2.0f)
                    curveTo(6.48f, 2.0f, 2.0f, 6.48f, 2.0f, 12.0f)
                    reflectiveCurveToRelative(4.48f, 10.0f, 10.0f, 10.0f)
                    reflectiveCurveToRelative(10.0f, -4.48f, 10.0f, -10.0f)
                    reflectiveCurveTo(17.52f, 2.0f, 12.0f, 2.0f)
                    close()
                    moveTo(17.0f, 13.0f)
                    lineTo(7.0f, 13.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(10.0f)
                    verticalLineToRelative(2.0f)
                    close()
                }
            }
        }

        val Error: ImageVector by lazy {
            materialIcon(name = "Filled.Error") {
                materialPath {
                    moveTo(12.0f, 2.0f)
                    curveTo(6.48f, 2.0f, 2.0f, 6.48f, 2.0f, 12.0f)
                    reflectiveCurveToRelative(4.48f, 10.0f, 10.0f, 10.0f)
                    reflectiveCurveToRelative(10.0f, -4.48f, 10.0f, -10.0f)
                    reflectiveCurveTo(17.52f, 2.0f, 12.0f, 2.0f)
                    close()
                    moveTo(13.0f, 17.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(2.0f)
                    close()
                    moveTo(13.0f, 13.0f)
                    horizontalLineToRelative(-2.0f)
                    lineTo(11.0f, 7.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(6.0f)
                    close()
                }
            }
        }

        val Event: ImageVector by lazy {
            materialIcon(name = "Filled.Event") {
                materialPath {
                    moveTo(17.0f, 12.0f)
                    horizontalLineToRelative(-5.0f)
                    verticalLineToRelative(5.0f)
                    horizontalLineToRelative(5.0f)
                    verticalLineToRelative(-5.0f)
                    close()
                    moveTo(16.0f, 1.0f)
                    verticalLineToRelative(2.0f)
                    lineTo(8.0f, 3.0f)
                    lineTo(8.0f, 1.0f)
                    lineTo(6.0f, 1.0f)
                    verticalLineToRelative(2.0f)
                    lineTo(5.0f, 3.0f)
                    curveToRelative(-1.11f, 0.0f, -1.99f, 0.9f, -1.99f, 2.0f)
                    lineTo(3.0f, 19.0f)
                    curveToRelative(0.0f, 1.1f, 0.89f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(14.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    lineTo(21.0f, 5.0f)
                    curveToRelative(0.0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                    horizontalLineToRelative(-1.0f)
                    lineTo(18.0f, 1.0f)
                    horizontalLineToRelative(-2.0f)
                    close()
                    moveTo(19.0f, 19.0f)
                    lineTo(5.0f, 19.0f)
                    lineTo(5.0f, 8.0f)
                    horizontalLineToRelative(14.0f)
                    verticalLineToRelative(11.0f)
                    close()
                }
            }
        }

        val Fullscreen: ImageVector by lazy {
            materialIcon(name = "Filled.Fullscreen") {
                materialPath {
                    moveTo(7.0f, 14.0f)
                    lineTo(5.0f, 14.0f)
                    verticalLineToRelative(5.0f)
                    horizontalLineToRelative(5.0f)
                    verticalLineToRelative(-2.0f)
                    lineTo(7.0f, 17.0f)
                    verticalLineToRelative(-3.0f)
                    close()
                    moveTo(5.0f, 10.0f)
                    horizontalLineToRelative(2.0f)
                    lineTo(7.0f, 7.0f)
                    horizontalLineToRelative(3.0f)
                    lineTo(10.0f, 5.0f)
                    lineTo(5.0f, 5.0f)
                    verticalLineToRelative(5.0f)
                    close()
                    moveTo(17.0f, 17.0f)
                    horizontalLineToRelative(-3.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(5.0f)
                    verticalLineToRelative(-5.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(3.0f)
                    close()
                    moveTo(14.0f, 5.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(3.0f)
                    verticalLineToRelative(3.0f)
                    horizontalLineToRelative(2.0f)
                    lineTo(19.0f, 5.0f)
                    horizontalLineToRelative(-5.0f)
                    close()
                }
            }
        }

        val HelpOutline: ImageVector by lazy {
            materialIcon(name = "Filled.HelpOutline") {
                materialPath {
                    moveTo(11.0f, 18.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(2.0f)
                    close()
                    moveTo(12.0f, 2.0f)
                    curveTo(6.48f, 2.0f, 2.0f, 6.48f, 2.0f, 12.0f)
                    reflectiveCurveToRelative(4.48f, 10.0f, 10.0f, 10.0f)
                    reflectiveCurveToRelative(10.0f, -4.48f, 10.0f, -10.0f)
                    reflectiveCurveTo(17.52f, 2.0f, 12.0f, 2.0f)
                    close()
                    moveTo(12.0f, 20.0f)
                    curveToRelative(-4.41f, 0.0f, -8.0f, -3.59f, -8.0f, -8.0f)
                    reflectiveCurveToRelative(3.59f, -8.0f, 8.0f, -8.0f)
                    reflectiveCurveToRelative(8.0f, 3.59f, 8.0f, 8.0f)
                    reflectiveCurveToRelative(-3.59f, 8.0f, -8.0f, 8.0f)
                    close()
                    moveTo(12.0f, 6.0f)
                    curveToRelative(-2.21f, 0.0f, -4.0f, 1.79f, -4.0f, 4.0f)
                    horizontalLineToRelative(2.0f)
                    curveToRelative(0.0f, -1.1f, 0.9f, -2.0f, 2.0f, -2.0f)
                    reflectiveCurveToRelative(2.0f, 0.9f, 2.0f, 2.0f)
                    curveToRelative(0.0f, 2.0f, -3.0f, 1.75f, -3.0f, 5.0f)
                    horizontalLineToRelative(2.0f)
                    curveToRelative(0.0f, -2.25f, 3.0f, -2.5f, 3.0f, -5.0f)
                    curveToRelative(0.0f, -2.21f, -1.79f, -4.0f, -4.0f, -4.0f)
                    close()
                }
            }
        }

        val Home: ImageVector by lazy {
            materialIcon(name = "Filled.Home") {
                materialPath {
                    moveTo(10.0f, 20.0f)
                    verticalLineToRelative(-6.0f)
                    horizontalLineToRelative(4.0f)
                    verticalLineToRelative(6.0f)
                    horizontalLineToRelative(5.0f)
                    verticalLineToRelative(-8.0f)
                    horizontalLineToRelative(3.0f)
                    lineTo(12.0f, 3.0f)
                    lineTo(2.0f, 12.0f)
                    horizontalLineToRelative(3.0f)
                    verticalLineToRelative(8.0f)
                    close()
                }
            }
        }

        val Info: ImageVector by lazy {
            materialIcon(name = "Filled.Info") {
                materialPath {
                    moveTo(12.0f, 2.0f)
                    curveTo(6.48f, 2.0f, 2.0f, 6.48f, 2.0f, 12.0f)
                    reflectiveCurveToRelative(4.48f, 10.0f, 10.0f, 10.0f)
                    reflectiveCurveToRelative(10.0f, -4.48f, 10.0f, -10.0f)
                    reflectiveCurveTo(17.52f, 2.0f, 12.0f, 2.0f)
                    close()
                    moveTo(13.0f, 17.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(-6.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(6.0f)
                    close()
                    moveTo(13.0f, 9.0f)
                    horizontalLineToRelative(-2.0f)
                    lineTo(11.0f, 7.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(2.0f)
                    close()
                }
            }
        }

        val Lock: ImageVector by lazy {
            materialIcon(name = "Filled.Lock") {
                materialPath {
                    moveTo(18.0f, 8.0f)
                    horizontalLineToRelative(-1.0f)
                    lineTo(17.0f, 6.0f)
                    curveToRelative(0.0f, -2.76f, -2.24f, -5.0f, -5.0f, -5.0f)
                    reflectiveCurveTo(7.0f, 3.24f, 7.0f, 6.0f)
                    verticalLineToRelative(2.0f)
                    lineTo(6.0f, 8.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
                    verticalLineToRelative(10.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(12.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    lineTo(20.0f, 10.0f)
                    curveToRelative(0.0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                    close()
                    moveTo(12.0f, 17.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, -0.9f, -2.0f, -2.0f)
                    reflectiveCurveToRelative(0.9f, -2.0f, 2.0f, -2.0f)
                    reflectiveCurveToRelative(2.0f, 0.9f, 2.0f, 2.0f)
                    reflectiveCurveToRelative(-0.9f, 2.0f, -2.0f, 2.0f)
                    close()
                    moveTo(15.1f, 8.0f)
                    lineTo(8.9f, 8.0f)
                    lineTo(8.9f, 6.0f)
                    curveToRelative(0.0f, -1.71f, 1.39f, -3.1f, 3.1f, -3.1f)
                    curveToRelative(1.71f, 0.0f, 3.1f, 1.39f, 3.1f, 3.1f)
                    verticalLineToRelative(2.0f)
                    close()
                }
            }
        }

        val Medication: ImageVector by lazy {
            materialIcon(name = "Filled.Medication") {
                materialPath {
                    moveTo(6.0f, 3.0f)
                    horizontalLineToRelative(12.0f)
                    verticalLineToRelative(2.0f)
                    horizontalLineToRelative(-12.0f)
                    close()
                }
                materialPath {
                    moveTo(17.0f, 6.0f)
                    horizontalLineTo(7.0f)
                    curveTo(5.9f, 6.0f, 5.0f, 6.9f, 5.0f, 8.0f)
                    verticalLineToRelative(11.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(10.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    verticalLineTo(8.0f)
                    curveTo(19.0f, 6.9f, 18.1f, 6.0f, 17.0f, 6.0f)
                    close()
                    moveTo(16.0f, 15.0f)
                    horizontalLineToRelative(-2.5f)
                    verticalLineToRelative(2.5f)
                    horizontalLineToRelative(-3.0f)
                    verticalLineTo(15.0f)
                    horizontalLineTo(8.0f)
                    verticalLineToRelative(-3.0f)
                    horizontalLineToRelative(2.5f)
                    verticalLineTo(9.5f)
                    horizontalLineToRelative(3.0f)
                    verticalLineTo(12.0f)
                    horizontalLineTo(16.0f)
                    verticalLineTo(15.0f)
                    close()
                }
            }
        }

        val MonitorHeart: ImageVector by lazy {
            materialIcon(name = "Filled.MonitorHeart") {
                materialPath {
                    moveTo(15.11f, 12.45f)
                    lineTo(14.0f, 10.24f)
                    lineToRelative(-3.11f, 6.21f)
                    curveTo(10.73f, 16.79f, 10.38f, 17.0f, 10.0f, 17.0f)
                    reflectiveCurveToRelative(-0.73f, -0.21f, -0.89f, -0.55f)
                    lineTo(7.38f, 13.0f)
                    horizontalLineTo(2.0f)
                    verticalLineToRelative(5.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(16.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    verticalLineToRelative(-5.0f)
                    horizontalLineToRelative(-6.0f)
                    curveTo(15.62f, 13.0f, 15.27f, 12.79f, 15.11f, 12.45f)
                    close()
                }
                materialPath {
                    moveTo(20.0f, 4.0f)
                    horizontalLineTo(4.0f)
                    curveTo(2.9f, 4.0f, 2.0f, 4.9f, 2.0f, 6.0f)
                    verticalLineToRelative(5.0f)
                    horizontalLineToRelative(6.0f)
                    curveToRelative(0.38f, 0.0f, 0.73f, 0.21f, 0.89f, 0.55f)
                    lineTo(10.0f, 13.76f)
                    lineToRelative(3.11f, -6.21f)
                    curveToRelative(0.34f, -0.68f, 1.45f, -0.68f, 1.79f, 0.0f)
                    lineTo(16.62f, 11.0f)
                    horizontalLineTo(22.0f)
                    verticalLineTo(6.0f)
                    curveTo(22.0f, 4.9f, 21.1f, 4.0f, 20.0f, 4.0f)
                    close()
                }
            }
        }

        val MoreVert: ImageVector by lazy {
            materialIcon(name = "Filled.MoreVert") {
                materialPath {
                    moveTo(12.0f, 8.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    reflectiveCurveToRelative(-0.9f, -2.0f, -2.0f, -2.0f)
                    reflectiveCurveToRelative(-2.0f, 0.9f, -2.0f, 2.0f)
                    reflectiveCurveToRelative(0.9f, 2.0f, 2.0f, 2.0f)
                    close()
                    moveTo(12.0f, 10.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
                    reflectiveCurveToRelative(0.9f, 2.0f, 2.0f, 2.0f)
                    reflectiveCurveToRelative(2.0f, -0.9f, 2.0f, -2.0f)
                    reflectiveCurveToRelative(-0.9f, -2.0f, -2.0f, -2.0f)
                    close()
                    moveTo(12.0f, 16.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
                    reflectiveCurveToRelative(0.9f, 2.0f, 2.0f, 2.0f)
                    reflectiveCurveToRelative(2.0f, -0.9f, 2.0f, -2.0f)
                    reflectiveCurveToRelative(-0.9f, -2.0f, -2.0f, -2.0f)
                    close()
                }
            }
        }

        val Notifications: ImageVector by lazy {
            materialIcon(name = "Filled.Notifications") {
                materialPath {
                    moveTo(12.0f, 22.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    horizontalLineToRelative(-4.0f)
                    curveToRelative(0.0f, 1.1f, 0.89f, 2.0f, 2.0f, 2.0f)
                    close()
                    moveTo(18.0f, 16.0f)
                    verticalLineToRelative(-5.0f)
                    curveToRelative(0.0f, -3.07f, -1.64f, -5.64f, -4.5f, -6.32f)
                    lineTo(13.5f, 4.0f)
                    curveToRelative(0.0f, -0.83f, -0.67f, -1.5f, -1.5f, -1.5f)
                    reflectiveCurveToRelative(-1.5f, 0.67f, -1.5f, 1.5f)
                    verticalLineToRelative(0.68f)
                    curveTo(7.63f, 5.36f, 6.0f, 7.92f, 6.0f, 11.0f)
                    verticalLineToRelative(5.0f)
                    lineToRelative(-2.0f, 2.0f)
                    verticalLineToRelative(1.0f)
                    horizontalLineToRelative(16.0f)
                    verticalLineToRelative(-1.0f)
                    lineToRelative(-2.0f, -2.0f)
                    close()
                }
            }
        }

        val NotificationsActive: ImageVector by lazy {
            materialIcon(name = "Filled.NotificationsActive") {
                materialPath {
                    moveTo(7.58f, 4.08f)
                    lineTo(6.15f, 2.65f)
                    curveTo(3.75f, 4.48f, 2.17f, 7.3f, 2.03f, 10.5f)
                    horizontalLineToRelative(2.0f)
                    curveToRelative(0.15f, -2.65f, 1.51f, -4.97f, 3.55f, -6.42f)
                    close()
                    moveTo(19.97f, 10.5f)
                    horizontalLineToRelative(2.0f)
                    curveToRelative(-0.15f, -3.2f, -1.73f, -6.02f, -4.12f, -7.85f)
                    lineToRelative(-1.42f, 1.43f)
                    curveToRelative(2.02f, 1.45f, 3.39f, 3.77f, 3.54f, 6.42f)
                    close()
                    moveTo(18.0f, 11.0f)
                    curveToRelative(0.0f, -3.07f, -1.64f, -5.64f, -4.5f, -6.32f)
                    lineTo(13.5f, 4.0f)
                    curveToRelative(0.0f, -0.83f, -0.67f, -1.5f, -1.5f, -1.5f)
                    reflectiveCurveToRelative(-1.5f, 0.67f, -1.5f, 1.5f)
                    verticalLineToRelative(0.68f)
                    curveTo(7.63f, 5.36f, 6.0f, 7.92f, 6.0f, 11.0f)
                    verticalLineToRelative(5.0f)
                    lineToRelative(-2.0f, 2.0f)
                    verticalLineToRelative(1.0f)
                    horizontalLineToRelative(16.0f)
                    verticalLineToRelative(-1.0f)
                    lineToRelative(-2.0f, -2.0f)
                    verticalLineToRelative(-5.0f)
                    close()
                    moveTo(12.0f, 22.0f)
                    curveToRelative(0.14f, 0.0f, 0.27f, -0.01f, 0.4f, -0.04f)
                    curveToRelative(0.65f, -0.14f, 1.18f, -0.58f, 1.44f, -1.18f)
                    curveToRelative(0.1f, -0.24f, 0.15f, -0.5f, 0.15f, -0.78f)
                    horizontalLineToRelative(-4.0f)
                    curveToRelative(0.01f, 1.1f, 0.9f, 2.0f, 2.01f, 2.0f)
                    close()
                }
            }
        }

        val QuestionAnswer: ImageVector by lazy {
            materialIcon(name = "Filled.QuestionAnswer") {
                materialPath {
                    moveTo(21.0f, 6.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(9.0f)
                    lineTo(6.0f, 15.0f)
                    verticalLineToRelative(2.0f)
                    curveToRelative(0.0f, 0.55f, 0.45f, 1.0f, 1.0f, 1.0f)
                    horizontalLineToRelative(11.0f)
                    lineToRelative(4.0f, 4.0f)
                    lineTo(22.0f, 7.0f)
                    curveToRelative(0.0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                    close()
                    moveTo(17.0f, 12.0f)
                    lineTo(17.0f, 3.0f)
                    curveToRelative(0.0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                    lineTo(3.0f, 2.0f)
                    curveToRelative(-0.55f, 0.0f, -1.0f, 0.45f, -1.0f, 1.0f)
                    verticalLineToRelative(14.0f)
                    lineToRelative(4.0f, -4.0f)
                    horizontalLineToRelative(10.0f)
                    curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
                    close()
                }
            }
        }

        val RadioButtonUnchecked: ImageVector by lazy {
            materialIcon(name = "Filled.RadioButtonUnchecked") {
                materialPath {
                    moveTo(12.0f, 2.0f)
                    curveTo(6.48f, 2.0f, 2.0f, 6.48f, 2.0f, 12.0f)
                    reflectiveCurveToRelative(4.48f, 10.0f, 10.0f, 10.0f)
                    reflectiveCurveToRelative(10.0f, -4.48f, 10.0f, -10.0f)
                    reflectiveCurveTo(17.52f, 2.0f, 12.0f, 2.0f)
                    close()
                    moveTo(12.0f, 20.0f)
                    curveToRelative(-4.42f, 0.0f, -8.0f, -3.58f, -8.0f, -8.0f)
                    reflectiveCurveToRelative(3.58f, -8.0f, 8.0f, -8.0f)
                    reflectiveCurveToRelative(8.0f, 3.58f, 8.0f, 8.0f)
                    reflectiveCurveToRelative(-3.58f, 8.0f, -8.0f, 8.0f)
                    close()
                }
            }
        }

        val Remove: ImageVector by lazy {
            materialIcon(name = "Filled.Remove") {
                materialPath {
                    moveTo(19.0f, 13.0f)
                    horizontalLineTo(5.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(14.0f)
                    verticalLineToRelative(2.0f)
                    close()
                }
            }
        }

        val RestartAlt: ImageVector by lazy {
            materialIcon(name = "Filled.RestartAlt") {
                materialPath {
                    moveTo(12.0f, 5.0f)
                    verticalLineTo(2.0f)
                    lineTo(8.0f, 6.0f)
                    lineToRelative(4.0f, 4.0f)
                    verticalLineTo(7.0f)
                    curveToRelative(3.31f, 0.0f, 6.0f, 2.69f, 6.0f, 6.0f)
                    curveToRelative(0.0f, 2.97f, -2.17f, 5.43f, -5.0f, 5.91f)
                    verticalLineToRelative(2.02f)
                    curveToRelative(3.95f, -0.49f, 7.0f, -3.85f, 7.0f, -7.93f)
                    curveTo(20.0f, 8.58f, 16.42f, 5.0f, 12.0f, 5.0f)
                    close()
                }
                materialPath {
                    moveTo(6.0f, 13.0f)
                    curveToRelative(0.0f, -1.65f, 0.67f, -3.15f, 1.76f, -4.24f)
                    lineTo(6.34f, 7.34f)
                    curveTo(4.9f, 8.79f, 4.0f, 10.79f, 4.0f, 13.0f)
                    curveToRelative(0.0f, 4.08f, 3.05f, 7.44f, 7.0f, 7.93f)
                    verticalLineToRelative(-2.02f)
                    curveTo(8.17f, 18.43f, 6.0f, 15.97f, 6.0f, 13.0f)
                    close()
                }
            }
        }

        val Restaurant: ImageVector by lazy {
            materialIcon(name = "Filled.Restaurant") {
                materialPath {
                    moveTo(11.0f, 9.0f)
                    lineTo(9.0f, 9.0f)
                    lineTo(9.0f, 2.0f)
                    lineTo(7.0f, 2.0f)
                    verticalLineToRelative(7.0f)
                    lineTo(5.0f, 9.0f)
                    lineTo(5.0f, 2.0f)
                    lineTo(3.0f, 2.0f)
                    verticalLineToRelative(7.0f)
                    curveToRelative(0.0f, 2.12f, 1.66f, 3.84f, 3.75f, 3.97f)
                    lineTo(6.75f, 22.0f)
                    horizontalLineToRelative(2.5f)
                    verticalLineToRelative(-9.03f)
                    curveTo(11.34f, 12.84f, 13.0f, 11.12f, 13.0f, 9.0f)
                    lineTo(13.0f, 2.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(7.0f)
                    close()
                    moveTo(16.0f, 6.0f)
                    verticalLineToRelative(8.0f)
                    horizontalLineToRelative(2.5f)
                    verticalLineToRelative(8.0f)
                    lineTo(21.0f, 22.0f)
                    lineTo(21.0f, 2.0f)
                    curveToRelative(-2.76f, 0.0f, -5.0f, 2.24f, -5.0f, 4.0f)
                    close()
                }
            }
        }

        val Schedule: ImageVector by lazy {
            materialIcon(name = "Filled.Schedule") {
                materialPath {
                    moveTo(11.99f, 2.0f)
                    curveTo(6.47f, 2.0f, 2.0f, 6.48f, 2.0f, 12.0f)
                    reflectiveCurveToRelative(4.47f, 10.0f, 9.99f, 10.0f)
                    curveTo(17.52f, 22.0f, 22.0f, 17.52f, 22.0f, 12.0f)
                    reflectiveCurveTo(17.52f, 2.0f, 11.99f, 2.0f)
                    close()
                    moveTo(12.0f, 20.0f)
                    curveToRelative(-4.42f, 0.0f, -8.0f, -3.58f, -8.0f, -8.0f)
                    reflectiveCurveToRelative(3.58f, -8.0f, 8.0f, -8.0f)
                    reflectiveCurveToRelative(8.0f, 3.58f, 8.0f, 8.0f)
                    reflectiveCurveToRelative(-3.58f, 8.0f, -8.0f, 8.0f)
                    close()
                }
                materialPath {
                    moveTo(12.5f, 7.0f)
                    horizontalLineTo(11.0f)
                    verticalLineToRelative(6.0f)
                    lineToRelative(5.25f, 3.15f)
                    lineToRelative(0.75f, -1.23f)
                    lineToRelative(-4.5f, -2.67f)
                    close()
                }
            }
        }

        val ScreenLockPortrait: ImageVector by lazy {
            materialIcon(name = "Filled.ScreenLockPortrait") {
                materialPath {
                    moveTo(10.0f, 16.0f)
                    horizontalLineToRelative(4.0f)
                    curveToRelative(0.55f, 0.0f, 1.0f, -0.45f, 1.0f, -1.0f)
                    verticalLineToRelative(-3.0f)
                    curveToRelative(0.0f, -0.55f, -0.45f, -1.0f, -1.0f, -1.0f)
                    verticalLineToRelative(-1.0f)
                    curveToRelative(0.0f, -1.11f, -0.9f, -2.0f, -2.0f, -2.0f)
                    curveToRelative(-1.11f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
                    verticalLineToRelative(1.0f)
                    curveToRelative(-0.55f, 0.0f, -1.0f, 0.45f, -1.0f, 1.0f)
                    verticalLineToRelative(3.0f)
                    curveToRelative(0.0f, 0.55f, 0.45f, 1.0f, 1.0f, 1.0f)
                    close()
                    moveTo(10.8f, 10.0f)
                    curveToRelative(0.0f, -0.66f, 0.54f, -1.2f, 1.2f, -1.2f)
                    curveToRelative(0.66f, 0.0f, 1.2f, 0.54f, 1.2f, 1.2f)
                    verticalLineToRelative(1.0f)
                    horizontalLineToRelative(-2.4f)
                    verticalLineToRelative(-1.0f)
                    close()
                    moveTo(17.0f, 1.0f)
                    lineTo(7.0f, 1.0f)
                    curveToRelative(-1.1f, 0.0f, -2.0f, 0.9f, -2.0f, 2.0f)
                    verticalLineToRelative(18.0f)
                    curveToRelative(0.0f, 1.1f, 0.9f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(10.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    lineTo(19.0f, 3.0f)
                    curveToRelative(0.0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                    close()
                    moveTo(17.0f, 19.0f)
                    lineTo(7.0f, 19.0f)
                    lineTo(7.0f, 5.0f)
                    horizontalLineToRelative(10.0f)
                    verticalLineToRelative(14.0f)
                    close()
                }
            }
        }

        val Settings: ImageVector by lazy {
            materialIcon(name = "Filled.Settings") {
                materialPath {
                    moveTo(19.14f, 12.94f)
                    curveToRelative(0.04f, -0.3f, 0.06f, -0.61f, 0.06f, -0.94f)
                    curveToRelative(0.0f, -0.32f, -0.02f, -0.64f, -0.07f, -0.94f)
                    lineToRelative(2.03f, -1.58f)
                    curveToRelative(0.18f, -0.14f, 0.23f, -0.41f, 0.12f, -0.61f)
                    lineToRelative(-1.92f, -3.32f)
                    curveToRelative(-0.12f, -0.22f, -0.37f, -0.29f, -0.59f, -0.22f)
                    lineToRelative(-2.39f, 0.96f)
                    curveToRelative(-0.5f, -0.38f, -1.03f, -0.7f, -1.62f, -0.94f)
                    lineTo(14.4f, 2.81f)
                    curveToRelative(-0.04f, -0.24f, -0.24f, -0.41f, -0.48f, -0.41f)
                    horizontalLineToRelative(-3.84f)
                    curveToRelative(-0.24f, 0.0f, -0.43f, 0.17f, -0.47f, 0.41f)
                    lineTo(9.25f, 5.35f)
                    curveTo(8.66f, 5.59f, 8.12f, 5.92f, 7.63f, 6.29f)
                    lineTo(5.24f, 5.33f)
                    curveToRelative(-0.22f, -0.08f, -0.47f, 0.0f, -0.59f, 0.22f)
                    lineTo(2.74f, 8.87f)
                    curveTo(2.62f, 9.08f, 2.66f, 9.34f, 2.86f, 9.48f)
                    lineToRelative(2.03f, 1.58f)
                    curveTo(4.84f, 11.36f, 4.8f, 11.69f, 4.8f, 12.0f)
                    reflectiveCurveToRelative(0.02f, 0.64f, 0.07f, 0.94f)
                    lineToRelative(-2.03f, 1.58f)
                    curveToRelative(-0.18f, 0.14f, -0.23f, 0.41f, -0.12f, 0.61f)
                    lineToRelative(1.92f, 3.32f)
                    curveToRelative(0.12f, 0.22f, 0.37f, 0.29f, 0.59f, 0.22f)
                    lineToRelative(2.39f, -0.96f)
                    curveToRelative(0.5f, 0.38f, 1.03f, 0.7f, 1.62f, 0.94f)
                    lineToRelative(0.36f, 2.54f)
                    curveToRelative(0.05f, 0.24f, 0.24f, 0.41f, 0.48f, 0.41f)
                    horizontalLineToRelative(3.84f)
                    curveToRelative(0.24f, 0.0f, 0.44f, -0.17f, 0.47f, -0.41f)
                    lineToRelative(0.36f, -2.54f)
                    curveToRelative(0.59f, -0.24f, 1.13f, -0.56f, 1.62f, -0.94f)
                    lineToRelative(2.39f, 0.96f)
                    curveToRelative(0.22f, 0.08f, 0.47f, 0.0f, 0.59f, -0.22f)
                    lineToRelative(1.92f, -3.32f)
                    curveToRelative(0.12f, -0.22f, 0.07f, -0.47f, -0.12f, -0.61f)
                    lineTo(19.14f, 12.94f)
                    close()
                    moveTo(12.0f, 15.6f)
                    curveToRelative(-1.98f, 0.0f, -3.6f, -1.62f, -3.6f, -3.6f)
                    reflectiveCurveToRelative(1.62f, -3.6f, 3.6f, -3.6f)
                    reflectiveCurveToRelative(3.6f, 1.62f, 3.6f, 3.6f)
                    reflectiveCurveTo(13.98f, 15.6f, 12.0f, 15.6f)
                    close()
                }
            }
        }

        val Thermostat: ImageVector by lazy {
            materialIcon(name = "Filled.Thermostat") {
                materialPath {
                    moveTo(15.0f, 13.0f)
                    verticalLineTo(5.0f)
                    curveToRelative(0.0f, -1.66f, -1.34f, -3.0f, -3.0f, -3.0f)
                    reflectiveCurveTo(9.0f, 3.34f, 9.0f, 5.0f)
                    verticalLineToRelative(8.0f)
                    curveToRelative(-1.21f, 0.91f, -2.0f, 2.37f, -2.0f, 4.0f)
                    curveToRelative(0.0f, 2.76f, 2.24f, 5.0f, 5.0f, 5.0f)
                    reflectiveCurveToRelative(5.0f, -2.24f, 5.0f, -5.0f)
                    curveTo(17.0f, 15.37f, 16.21f, 13.91f, 15.0f, 13.0f)
                    close()
                    moveTo(11.0f, 11.0f)
                    verticalLineTo(5.0f)
                    curveToRelative(0.0f, -0.55f, 0.45f, -1.0f, 1.0f, -1.0f)
                    reflectiveCurveToRelative(1.0f, 0.45f, 1.0f, 1.0f)
                    verticalLineToRelative(1.0f)
                    horizontalLineToRelative(-1.0f)
                    verticalLineToRelative(1.0f)
                    horizontalLineToRelative(1.0f)
                    verticalLineToRelative(1.0f)
                    verticalLineToRelative(1.0f)
                    horizontalLineToRelative(-1.0f)
                    verticalLineToRelative(1.0f)
                    horizontalLineToRelative(1.0f)
                    verticalLineToRelative(1.0f)
                    horizontalLineTo(11.0f)
                    close()
                }
            }
        }

        val Today: ImageVector by lazy {
            materialIcon(name = "Filled.Today") {
                materialPath {
                    moveTo(19.0f, 3.0f)
                    horizontalLineToRelative(-1.0f)
                    lineTo(18.0f, 1.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(2.0f)
                    lineTo(8.0f, 3.0f)
                    lineTo(8.0f, 1.0f)
                    lineTo(6.0f, 1.0f)
                    verticalLineToRelative(2.0f)
                    lineTo(5.0f, 3.0f)
                    curveToRelative(-1.11f, 0.0f, -1.99f, 0.9f, -1.99f, 2.0f)
                    lineTo(3.0f, 19.0f)
                    curveToRelative(0.0f, 1.1f, 0.89f, 2.0f, 2.0f, 2.0f)
                    horizontalLineToRelative(14.0f)
                    curveToRelative(1.1f, 0.0f, 2.0f, -0.9f, 2.0f, -2.0f)
                    lineTo(21.0f, 5.0f)
                    curveToRelative(0.0f, -1.1f, -0.9f, -2.0f, -2.0f, -2.0f)
                    close()
                    moveTo(19.0f, 19.0f)
                    lineTo(5.0f, 19.0f)
                    lineTo(5.0f, 8.0f)
                    horizontalLineToRelative(14.0f)
                    verticalLineToRelative(11.0f)
                    close()
                    moveTo(7.0f, 10.0f)
                    horizontalLineToRelative(5.0f)
                    verticalLineToRelative(5.0f)
                    lineTo(7.0f, 15.0f)
                    close()
                }
            }
        }

        val Visibility: ImageVector by lazy {
            materialIcon(name = "Filled.Visibility") {
                materialPath {
                    moveTo(12.0f, 4.5f)
                    curveTo(7.0f, 4.5f, 2.73f, 7.61f, 1.0f, 12.0f)
                    curveToRelative(1.73f, 4.39f, 6.0f, 7.5f, 11.0f, 7.5f)
                    reflectiveCurveToRelative(9.27f, -3.11f, 11.0f, -7.5f)
                    curveToRelative(-1.73f, -4.39f, -6.0f, -7.5f, -11.0f, -7.5f)
                    close()
                    moveTo(12.0f, 17.0f)
                    curveToRelative(-2.76f, 0.0f, -5.0f, -2.24f, -5.0f, -5.0f)
                    reflectiveCurveToRelative(2.24f, -5.0f, 5.0f, -5.0f)
                    reflectiveCurveToRelative(5.0f, 2.24f, 5.0f, 5.0f)
                    reflectiveCurveToRelative(-2.24f, 5.0f, -5.0f, 5.0f)
                    close()
                    moveTo(12.0f, 9.0f)
                    curveToRelative(-1.66f, 0.0f, -3.0f, 1.34f, -3.0f, 3.0f)
                    reflectiveCurveToRelative(1.34f, 3.0f, 3.0f, 3.0f)
                    reflectiveCurveToRelative(3.0f, -1.34f, 3.0f, -3.0f)
                    reflectiveCurveToRelative(-1.34f, -3.0f, -3.0f, -3.0f)
                    close()
                }
            }
        }

        val VisibilityOff: ImageVector by lazy {
            materialIcon(name = "Filled.VisibilityOff") {
                materialPath {
                    moveTo(12.0f, 7.0f)
                    curveToRelative(2.76f, 0.0f, 5.0f, 2.24f, 5.0f, 5.0f)
                    curveToRelative(0.0f, 0.65f, -0.13f, 1.26f, -0.36f, 1.83f)
                    lineToRelative(2.92f, 2.92f)
                    curveToRelative(1.51f, -1.26f, 2.7f, -2.89f, 3.43f, -4.75f)
                    curveToRelative(-1.73f, -4.39f, -6.0f, -7.5f, -11.0f, -7.5f)
                    curveToRelative(-1.4f, 0.0f, -2.74f, 0.25f, -3.98f, 0.7f)
                    lineToRelative(2.16f, 2.16f)
                    curveTo(10.74f, 7.13f, 11.35f, 7.0f, 12.0f, 7.0f)
                    close()
                    moveTo(2.0f, 4.27f)
                    lineToRelative(2.28f, 2.28f)
                    lineToRelative(0.46f, 0.46f)
                    curveTo(3.08f, 8.3f, 1.78f, 10.02f, 1.0f, 12.0f)
                    curveToRelative(1.73f, 4.39f, 6.0f, 7.5f, 11.0f, 7.5f)
                    curveToRelative(1.55f, 0.0f, 3.03f, -0.3f, 4.38f, -0.84f)
                    lineToRelative(0.42f, 0.42f)
                    lineTo(19.73f, 22.0f)
                    lineTo(21.0f, 20.73f)
                    lineTo(3.27f, 3.0f)
                    lineTo(2.0f, 4.27f)
                    close()
                    moveTo(7.53f, 9.8f)
                    lineToRelative(1.55f, 1.55f)
                    curveToRelative(-0.05f, 0.21f, -0.08f, 0.43f, -0.08f, 0.65f)
                    curveToRelative(0.0f, 1.66f, 1.34f, 3.0f, 3.0f, 3.0f)
                    curveToRelative(0.22f, 0.0f, 0.44f, -0.03f, 0.65f, -0.08f)
                    lineToRelative(1.55f, 1.55f)
                    curveToRelative(-0.67f, 0.33f, -1.41f, 0.53f, -2.2f, 0.53f)
                    curveToRelative(-2.76f, 0.0f, -5.0f, -2.24f, -5.0f, -5.0f)
                    curveToRelative(0.0f, -0.79f, 0.2f, -1.53f, 0.53f, -2.2f)
                    close()
                    moveTo(11.84f, 9.02f)
                    lineToRelative(3.15f, 3.15f)
                    lineToRelative(0.02f, -0.16f)
                    curveToRelative(0.0f, -1.66f, -1.34f, -3.0f, -3.0f, -3.0f)
                    lineToRelative(-0.17f, 0.01f)
                    close()
                }
            }
        }

        val Warning: ImageVector by lazy {
            materialIcon(name = "Filled.Warning") {
                materialPath {
                    moveTo(1.0f, 21.0f)
                    horizontalLineToRelative(22.0f)
                    lineTo(12.0f, 2.0f)
                    lineTo(1.0f, 21.0f)
                    close()
                    moveTo(13.0f, 18.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(-2.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(2.0f)
                    close()
                    moveTo(13.0f, 14.0f)
                    horizontalLineToRelative(-2.0f)
                    verticalLineToRelative(-4.0f)
                    horizontalLineToRelative(2.0f)
                    verticalLineToRelative(4.0f)
                    close()
                }
            }
        }
    }

    object AutoMirrored {
        object Filled {
            val KeyboardArrowLeft: ImageVector by lazy {
                materialIcon(name = "AutoMirrored.Filled.KeyboardArrowLeft", autoMirror = true) {
                    materialPath {
                        moveTo(15.41f, 16.59f)
                        lineTo(10.83f, 12.0f)
                        lineToRelative(4.58f, -4.59f)
                        lineTo(14.0f, 6.0f)
                        lineToRelative(-6.0f, 6.0f)
                        lineToRelative(6.0f, 6.0f)
                        lineToRelative(1.41f, -1.41f)
                        close()
                    }
                }
            }

            val KeyboardArrowRight: ImageVector by lazy {
                materialIcon(name = "AutoMirrored.Filled.KeyboardArrowRight", autoMirror = true) {
                    materialPath {
                        moveTo(8.59f, 16.59f)
                        lineTo(13.17f, 12.0f)
                        lineTo(8.59f, 7.41f)
                        lineTo(10.0f, 6.0f)
                        lineToRelative(6.0f, 6.0f)
                        lineToRelative(-6.0f, 6.0f)
                        lineToRelative(-1.41f, -1.41f)
                        close()
                    }
                }
            }

            val Undo: ImageVector by lazy {
                materialIcon(name = "AutoMirrored.Filled.Undo", autoMirror = true) {
                    materialPath {
                        moveTo(12.5f, 8.0f)
                        curveToRelative(-2.65f, 0.0f, -5.05f, 0.99f, -6.9f, 2.6f)
                        lineTo(2.0f, 7.0f)
                        verticalLineToRelative(9.0f)
                        horizontalLineToRelative(9.0f)
                        lineToRelative(-3.62f, -3.62f)
                        curveToRelative(1.39f, -1.16f, 3.16f, -1.88f, 5.12f, -1.88f)
                        curveToRelative(3.54f, 0.0f, 6.55f, 2.31f, 7.6f, 5.5f)
                        lineToRelative(2.37f, -0.78f)
                        curveTo(21.08f, 11.03f, 17.15f, 8.0f, 12.5f, 8.0f)
                        close()
                    }
                }
            }

            val VolumeUp: ImageVector by lazy {
                materialIcon(name = "AutoMirrored.Filled.VolumeUp", autoMirror = true) {
                    materialPath {
                        moveTo(3.0f, 9.0f)
                        verticalLineToRelative(6.0f)
                        horizontalLineToRelative(4.0f)
                        lineToRelative(5.0f, 5.0f)
                        lineTo(12.0f, 4.0f)
                        lineTo(7.0f, 9.0f)
                        lineTo(3.0f, 9.0f)
                        close()
                        moveTo(16.5f, 12.0f)
                        curveToRelative(0.0f, -1.77f, -1.02f, -3.29f, -2.5f, -4.03f)
                        verticalLineToRelative(8.05f)
                        curveToRelative(1.48f, -0.73f, 2.5f, -2.25f, 2.5f, -4.02f)
                        close()
                        moveTo(14.0f, 3.23f)
                        verticalLineToRelative(2.06f)
                        curveToRelative(2.89f, 0.86f, 5.0f, 3.54f, 5.0f, 6.71f)
                        reflectiveCurveToRelative(-2.11f, 5.85f, -5.0f, 6.71f)
                        verticalLineToRelative(2.06f)
                        curveToRelative(4.01f, -0.91f, 7.0f, -4.49f, 7.0f, -8.77f)
                        reflectiveCurveToRelative(-2.99f, -7.86f, -7.0f, -8.77f)
                        close()
                    }
                }
            }
        }
    }
}

private const val MATERIAL_ICON_SIZE = 24f

private inline fun materialIcon(
    name: String,
    autoMirror: Boolean = false,
    block: ImageVector.Builder.() -> ImageVector.Builder,
): ImageVector = ImageVector.Builder(
    name = name,
    defaultWidth = MATERIAL_ICON_SIZE.dp,
    defaultHeight = MATERIAL_ICON_SIZE.dp,
    viewportWidth = MATERIAL_ICON_SIZE,
    viewportHeight = MATERIAL_ICON_SIZE,
    autoMirror = autoMirror,
).block().build()

private inline fun ImageVector.Builder.materialPath(
    fillAlpha: Float = 1f,
    strokeAlpha: Float = 1f,
    pathFillType: PathFillType = PathFillType.NonZero,
    pathBuilder: PathBuilder.() -> Unit,
) = path(
    fill = SolidColor(Color.Black),
    fillAlpha = fillAlpha,
    stroke = null,
    strokeAlpha = strokeAlpha,
    strokeLineWidth = 1f,
    strokeLineCap = StrokeCap.Butt,
    strokeLineJoin = StrokeJoin.Bevel,
    strokeLineMiter = 1f,
    pathFillType = pathFillType,
    pathBuilder = pathBuilder,
)
