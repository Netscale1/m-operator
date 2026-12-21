package com.moperator.ui

import com.moperator.gfx.Paint
import com.moperator.gfx.PaintAlign
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.key
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import com.moperator.gfx.asImageBitmap
import com.moperator.gfx.height
import com.moperator.gfx.width
import com.moperator.platform.Assets
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.moperator.media.ProjectInfo

/**
 * FILE: every song as a row of its four tracks' clips. Tap a song to select it; the selected one
 * can be copied, and then exported (if it's the loaded one) or loaded / deleted.
 */
@Composable
fun FileScreen(state: AppState) {
    var renaming by remember { mutableStateOf<ProjectInfo?>(null) }
    renaming?.let { project ->
        RenameProject(project.name, { state.renameProject(project.id, it) }) { renaming = null }
    }
    var licenses by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    if (licenses) return Licenses { licenses = false }
    if (confirmDelete) return ConfirmDelete(onAbort = { confirmDelete = false }) { confirmDelete = false; state.deleteProject(state.fileSel) }
    Column(Modifier.fillMaxSize().background(CREAM).barsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 25.dp, end = 22.dp, top = 20.dp, bottom = 22.dp), verticalAlignment = Alignment.CenterVertically) {
            Label("NEW", 16.sp, INK, Modifier.clickable(interactionSource = null, indication = null) { state.newProject() }.padding(6.dp), spacing = 0.sp, literal = true, plain = true)
            Spacer(Modifier.width(5.dp))
            Label("LICENSES", 16.sp, INK, Modifier.clickable(interactionSource = null, indication = null) { licenses = true }.padding(6.dp), spacing = 0.sp, literal = true, plain = true)
            Spacer(Modifier.weight(1f))
            Column(Modifier.clickable(interactionSource = null, indication = null) { state.closeFile() }.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Label("DONE", 16.sp, INK, spacing = 0.sp, literal = true, plain = true)
                Box(Modifier.width(46.dp).height(3.dp).background(ORANGE))
            }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            state.projects.forEach { p -> SongRow(state, p) { renaming = p } }
        }

        if (state.fileSel.isNotEmpty()) FileBar(state) { confirmDelete = true }
    }
}

@Composable
private fun RenameProject(name: String, save: (String) -> Boolean, close: () -> Unit) {
    var text by remember { mutableStateOf(TextFieldValue(name, TextRange(0, name.length))) }
    var failed by remember { mutableStateOf(false) }
    val focus = remember { FocusRequester() }
    fun submit() {
        if (text.text.isBlank()) return
        if (save(text.text)) close() else failed = true
    }
    Dialog(onDismissRequest = close) {
        Column(Modifier.wakes(LocalPace.current).fillMaxWidth().background(CREAM, RoundedCornerShape(14.dp)).padding(20.dp)) {
            Label("RENAME PROJECT", 14.sp, INK)
            Spacer(Modifier.height(16.dp))
            BasicTextField(text, { text = it; failed = false },
                Modifier.fillMaxWidth().focusRequester(focus).background(Color.White).padding(12.dp),
                singleLine = true, textStyle = TextStyle(color = INK, fontSize = 17.sp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }))
            LaunchedEffect(Unit) { focus.requestFocus() }
            if (failed) Label("Could not save project", 13.sp, Color(Pal.CRIMSON), literal = true)
            Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Label("CANCEL", 14.sp, INK, Modifier.clickable(interactionSource = null, indication = null, onClick = close).padding(10.dp))
                Spacer(Modifier.weight(1f))
                Label("SAVE", 14.sp, if (text.text.isBlank()) MUTED else NAVY,
                    Modifier.clickable(interactionSource = null, indication = null, enabled = text.text.isNotBlank()) { submit() }.padding(10.dp))
            }
        }
    }
}

@Composable
private fun SongRow(state: AppState, p: ProjectInfo, rename: () -> Unit) {
    val loaded = p.id == state.projectId
    val selected = p.id == state.fileSel
    Column(Modifier.fillMaxWidth().clickable(interactionSource = null, indication = null) { state.selectFile(p.id) }.padding(vertical = 6.dp)) {

        Label(p.name, 15.sp, if (selected) INK else MUTED, Modifier.padding(start = 68.dp).clickable(interactionSource = null, indication = null, onClick = rename).padding(bottom = 4.dp), literal = true, plain = true)
        // every row sits on a light band
        Row(Modifier.fillMaxWidth().background(Color(0xFFE1DDD7)), verticalAlignment = Alignment.CenterVertically) {
            Canvas(Modifier.width(60.dp).height(76.dp)) {
                hatch(if (selected) Color(Pal.GREEN) else Color(0xFFBDBAB3))
                if (loaded) drawLabel("LOADED", size.width / 2, size.height * 0.4f, size.height * 0.15f, if (selected) Color(Pal.GREEN) else MUTED, PaintAlign.CENTER, plain = true)
            }
            Row(Modifier.weight(1f).padding(horizontal = 4.dp)) {
                for (t in 0 until 4) {
                    ClipTile(state, p.tracks.getOrNull(t), t, Modifier.weight(1f).padding(horizontal = 3.dp))
                }
            }
            Canvas(Modifier.width(60.dp).height(76.dp)) {
                hatch(if (selected) Color(Pal.GREEN) else Color(0xFFBDBAB3))
                if (loaded) drawLabel("LOADED", size.width / 2, size.height * 0.4f, size.height * 0.15f, if (selected) Color(Pal.GREEN) else MUTED, PaintAlign.CENTER, plain = true)
            }
        }
    }
}

/** One track's clip: its picture, or the track colour with a camera when it has none. */
@Composable
private fun ClipTile(state: AppState, clipId: String?, t: Int, modifier: Modifier) {
    val bmp = clipId?.let { state.clipThumb(it) }
    Canvas(modifier.aspectRatio(1f)) {
        val r = CornerRadius(size.width * 0.06f)
        if (bmp != null) {
            val img = bmp.asImageBitmap()
            // centre-crop to a square
            val side = minOf(bmp.width, bmp.height)
            clipPath(androidx.compose.ui.graphics.Path().apply { addRoundRect(androidx.compose.ui.geometry.RoundRect(androidx.compose.ui.geometry.Rect(Offset.Zero, size), r)) }) {
                drawImage(
                    img,
                    srcOffset = IntOffset((bmp.width - side) / 2, (bmp.height - side) / 2),
                    srcSize = IntSize(side, side),
                    dstSize = IntSize(size.width.toInt(), size.height.toInt()),
                    colorFilter = androidx.compose.ui.graphics.ColorFilter.colorMatrix(androidx.compose.ui.graphics.ColorMatrix().apply { setToSaturation(0.4f) }),
                )

                drawRect(Color(0xFF6A1A3C), blendMode = androidx.compose.ui.graphics.BlendMode.Multiply)
            }
        } else {
            drawRoundRect(Color(EMPTY_TILE[t]), cornerRadius = r)
            camera(CREAM.copy(alpha = 0.85f))
        }
    }
}

private val EMPTY_TILE = longArrayOf(0xFF8A1D41, 0xFFB8431A, 0xFF295473, 0xFFB78A00)

@Composable
private fun Licenses(onDone: () -> Unit) {
    val notices = platformNotices
    val sections = remember { notices.sections.map { (heading, files) -> heading to files.joinToString("\n\n") { Assets.read(it).decodeToString() } } }
    Column(Modifier.fillMaxSize().background(Color(0xFFB7B4BD)).barsPadding()) {
        Row(Modifier.fillMaxWidth().padding(end = 22.dp, top = 14.dp, bottom = 10.dp)) {
            Spacer(Modifier.weight(1f))
            Label("DONE", 15.sp, Color(0xFF8C8C96), Modifier.clickable(interactionSource = null, indication = null, onClick = onDone).padding(6.dp), spacing = 1.sp, literal = true)
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 32.dp)) {
            for ((name, owner) in notices.apache) {
                Label(name, 11.sp, Color(0xFF55545C), Modifier.padding(top = 18.dp, bottom = 6.dp), literal = true)
                Label("Copyright $owner", 10.sp, Color(0xFF55545C), lines = 3, literal = true)
            }
            Label(APACHE, 10.sp, Color(0xFF55545C), Modifier.padding(top = 24.dp), lines = 40, literal = true)
            for ((heading, text) in sections) {
                Label(heading, 11.sp, Color(0xFF55545C), Modifier.padding(top = 24.dp, bottom = 6.dp), literal = true)
                Label(text, 10.sp, Color(0xFF55545C), lines = 1000, literal = true)
            }
            Label("MICHROMA", 11.sp, Color(0xFF55545C), Modifier.padding(top = 24.dp, bottom = 6.dp), literal = true)
            Label(OFL, 10.sp, Color(0xFF55545C), Modifier.padding(bottom = 32.dp), lines = 200, literal = true)
        }
    }
}

private const val APACHE = """All of the above are licensed under the Apache License, Version 2.0 (the "License"); you may not use these files except in compliance with the License. You may obtain a copy of the License at

https://www.apache.org/licenses/LICENSE-2.0

Unless required by applicable law or agreed to in writing, software distributed under the License is distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the License for the specific language governing permissions and limitations under the License."""

private const val OFL = """Copyright 2011 The Michroma Project Authors (https://github.com/googlefonts/Michroma-font)

This Font Software is licensed under the SIL Open Font License, Version 1.1.
This license is copied below, and is also available with a FAQ at:
https://scripts.sil.org/OFL


-----------------------------------------------------------
SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007
-----------------------------------------------------------

PREAMBLE
The goals of the Open Font License (OFL) are to stimulate worldwide
development of collaborative font projects, to support the font creation
efforts of academic and linguistic communities, and to provide a free and
open framework in which fonts may be shared and improved in partnership
with others.

The OFL allows the licensed fonts to be used, studied, modified and
redistributed freely as long as they are not sold by themselves. The
fonts, including any derivative works, can be bundled, embedded,
redistributed and/or sold with any software provided that any reserved
names are not used by derivative works. The fonts and derivatives,
however, cannot be released under any other type of license. The
requirement for fonts to remain under this license does not apply
to any document created using the fonts or their derivatives.

DEFINITIONS
"Font Software" refers to the set of files released by the Copyright
Holder(s) under this license and clearly marked as such. This may
include source files, build scripts and documentation.

"Reserved Font Name" refers to any names specified as such after the
copyright statement(s).

"Original Version" refers to the collection of Font Software components as
distributed by the Copyright Holder(s).

"Modified Version" refers to any derivative made by adding to, deleting,
or substituting -- in part or in whole -- any of the components of the
Original Version, by changing formats or by porting the Font Software to a
new environment.

"Author" refers to any designer, engineer, programmer, technical
writer or other person who contributed to the Font Software.

PERMISSION & CONDITIONS
Permission is hereby granted, free of charge, to any person obtaining
a copy of the Font Software, to use, study, copy, merge, embed, modify,
redistribute, and sell modified and unmodified copies of the Font
Software, subject to the following conditions:

1) Neither the Font Software nor any of its individual components,
in Original or Modified Versions, may be sold by itself.

2) Original or Modified Versions of the Font Software may be bundled,
redistributed and/or sold with any software, provided that each copy
contains the above copyright notice and this license. These can be
included either as stand-alone text files, human-readable headers or
in the appropriate machine-readable metadata fields within text or
binary files as long as those fields can be easily viewed by the user.

3) No Modified Version of the Font Software may use the Reserved Font
Name(s) unless explicit written permission is granted by the corresponding
Copyright Holder. This restriction only applies to the primary font name as
presented to the users.

4) The name(s) of the Copyright Holder(s) or the Author(s) of the Font
Software shall not be used to promote, endorse or advertise any
Modified Version, except to acknowledge the contribution(s) of the
Copyright Holder(s) and the Author(s) or with their explicit written
permission.

5) The Font Software, modified or unmodified, in part or in whole,
must be distributed entirely under this license, and must not be
distributed under any other license. The requirement for fonts to
remain under this license does not apply to any document created
using the Font Software.

TERMINATION
This license becomes null and void if any of the above conditions are
not met.

DISCLAIMER
THE FONT SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO ANY WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT
OF COPYRIGHT, PATENT, TRADEMARK, OR OTHER RIGHT. IN NO EVENT SHALL THE
COPYRIGHT HOLDER BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
INCLUDING ANY GENERAL, SPECIAL, INDIRECT, INCIDENTAL, OR CONSEQUENTIAL
DAMAGES, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
FROM, OUT OF THE USE OR INABILITY TO USE THE FONT SOFTWARE OR FROM
OTHER DEALINGS IN THE FONT SOFTWARE."""

/** A film camera on a tripod, the empty-clip sign. */
private fun DrawScope.camera(c: Color) {
    val w = size.width
    val h = size.height
    drawCircle(c, w * 0.11f, Offset(w * 0.36f, h * 0.27f))
    drawCircle(c, w * 0.11f, Offset(w * 0.6f, h * 0.27f))
    drawRoundRect(c, Offset(w * 0.24f, h * 0.36f), Size(w * 0.46f, h * 0.24f), CornerRadius(w * 0.03f))
    val lens = androidx.compose.ui.graphics.Path().apply {
        moveTo(w * 0.7f, h * 0.43f)
        lineTo(w * 0.84f, h * 0.37f)
        lineTo(w * 0.84f, h * 0.59f)
        lineTo(w * 0.7f, h * 0.53f)
        close()
    }
    drawPath(lens, c)
    drawLine(c, Offset(w * 0.47f, h * 0.6f), Offset(w * 0.3f, h * 0.88f), w * 0.03f)
    drawLine(c, Offset(w * 0.47f, h * 0.6f), Offset(w * 0.47f, h * 0.88f), w * 0.03f)
    drawLine(c, Offset(w * 0.47f, h * 0.6f), Offset(w * 0.64f, h * 0.88f), w * 0.03f)
}

private fun DrawScope.hatch(c: Color) {
    clipRect {
        var x = -size.height
        while (x < size.width) {
            drawLine(c, Offset(x, size.height), Offset(x + size.height, 0f), 4.5f)
            x += 27f
        }
    }
}

@Composable
private fun FileBar(state: AppState, onDelete: () -> Unit) {
    val loaded = state.fileSel == state.projectId
    Box(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 22.dp), contentAlignment = Alignment.Center) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 18.dp), verticalAlignment = Alignment.CenterVertically) {
            // COPY: a striped disc
            Canvas(Modifier.size(42.dp).clickable(interactionSource = null, indication = null) { state.copyProject() }) {
                drawCircle(Color(0xFFD9E3EA))
                clipPath(androidx.compose.ui.graphics.Path().apply { addOval(androidx.compose.ui.geometry.Rect(Offset.Zero, size)) }) {
                    var x = -size.height
                    while (x < size.width) {
                        drawLine(Color(Pal.TEAL), Offset(x, size.height), Offset(x + size.height, 0f), 3f)
                        x += 8f
                    }
                }
                drawCircle(CREAM, size.width * 0.3f)
                drawLabel("COPY", size.width / 2, size.height * 0.58f, size.height * 0.2f, Color(Pal.TEAL), PaintAlign.CENTER)
            }
            Spacer(Modifier.weight(1f))
            if (loaded) {
                Label("EXPORT", 14.sp, INK, Modifier.clickable(interactionSource = null, indication = null) { state.export() }.padding(8.dp), spacing = 0.sp, literal = true, plain = true)
                Record { state.export() }
            } else {
                Label("LOAD", 14.sp, INK, Modifier.clickable(interactionSource = null, indication = null) { state.openProject(state.fileSel) }.padding(8.dp), spacing = 0.sp, literal = true, plain = true)
                key(state.fileSel) { LoadIcon(Color(0xFF2F6188)) { state.openProject(state.fileSel) } }
            }
        }
        if (!loaded) {
            Label("DELETE", 14.sp, INK, Modifier.clickable(interactionSource = null, indication = null) { onDelete() }.padding(8.dp), spacing = 0.sp, literal = true, plain = true)
        }
    }
}

@Composable
private fun Modifier.discEntrance(): Modifier {
    val sizeIn = remember { Animatable(0f) }
    LaunchedEffect(sizeIn) {
        sizeIn.animateTo(1.16f, tween(267, easing = LinearEasing))
        sizeIn.animateTo(1f, tween(34, easing = LinearEasing))
    }
    return graphicsLayer { scaleX = sizeIn.value; scaleY = sizeIn.value }
}

@Composable
private fun Record(onClick: () -> Unit) {
    Canvas(Modifier.size(42.dp).clickable(interactionSource = null, indication = null, onClick = onClick).padding(2.dp).discEntrance()) {
        val r = size.minDimension / 2
        drawCircle(Color(0xFFB8952F))
        drawCircle(CREAM, r * 0.32f)
        drawCircle(Color(0xFFB8952F), r * 0.06f)
        for (i in -1..1) {
            val shift = Offset(i * .10f * r, i * .10f * r)
            val inner = center + Offset(-.30f * r, .30f * r) + shift
            val outer = center + Offset(-.67f * r, .67f * r) + shift
            drawLine(CREAM, inner, outer, r * .09f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
        }
    }
}

@Composable
private fun LoadIcon(color: Color, onClick: () -> Unit) {
    val progress = remember { Animatable(0f) }
    LaunchedEffect(progress) {
        progress.animateTo(1f, tween(1000, easing = LinearEasing))
    }
    Canvas(Modifier.size(42.dp).clickable(interactionSource = null, indication = null, onClick = onClick)
        .padding(2.dp).graphicsLayer {
            val t = progress.value
            val remaining = 1f - t
            rotationZ = 90f * remaining * remaining
            val growth = (t / .2f).coerceAtMost(1f)
            scaleX = growth
            scaleY = growth
        }) {
        settingsIcon(color)
    }
}

@Composable
private fun ConfirmDelete(onAbort: () -> Unit, onConfirm: () -> Unit) {
    val navy = Color(0xFF20255E)
    Box(Modifier.fillMaxSize().background(navy).barsPadding()) {
        Column(Modifier.align(Alignment.TopEnd).padding(top = 14.dp, end = 22.dp).clickable(interactionSource = null, indication = null) { onAbort() }.padding(6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Label("ABORT", 16.sp, CREAM, spacing = 0.sp, literal = true, plain = true)
            Box(Modifier.width(46.dp).height(3.dp).background(CREAM))
        }
        Label(
            "CONFIRM DELETE", 14.sp, CREAM,
            Modifier.align(Alignment.Center).background(Color(Pal.ORANGE), RoundedCornerShape(3.dp)).clickable(interactionSource = null, indication = null) { onConfirm() }.padding(horizontal = 28.dp, vertical = 14.dp),
            spacing = 0.sp, literal = true, plain = true,
        )
    }
}
