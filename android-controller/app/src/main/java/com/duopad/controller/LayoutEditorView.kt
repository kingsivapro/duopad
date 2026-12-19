package com.duopad.controller

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.util.AttributeSet
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Interactive layout editor: draws all pad controls using the same normalized
 * coordinate space as [GamepadView], lets the user drag to move and drag the
 * corner handle to resize. Selected control is drawn on top with a glow.
 *
 * The four face buttons (A/B/X/Y) are grouped in one box: dragging the box (or
 * any of its buttons) moves all four together, and resizing the box scales the
 * whole cluster so the diamond arrangement stays intact.
 */
class LayoutEditorView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private companion object {
        const val MIN_W = 0.055f
        const val MIN_H = 0.070f
        val FACE_CONTROLS = listOf(
            ControlType.BTN_A, ControlType.BTN_B, ControlType.BTN_X, ControlType.BTN_Y
        )
        val FACE_SET = FACE_CONTROLS.toSet()
    }

    private val density = resources.displayMetrics.density
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val boldFace = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
    private val padRect = RectF()
    private val norm = mutableMapOf<ControlType, RectF>()
    private val px = mutableMapOf<ControlType, RectF>()
    private val groupPadPx = 6f * density
    private val handleRadius = 10f * density

    private val accent = ContextCompat.getColor(context, R.color.accent_primary)
    private val bg = Color.parseColor("#04070D")
    private val panelTop = Color.parseColor("#081923")
    private val panelBottom = Color.parseColor("#03090F")
    private val surface = Color.parseColor("#0A1823")
    private val border = Color.parseColor("#1E3A4C")
    private val structuralBorder = Color.parseColor("#2B6C84")
    private val textColor = Color.parseColor("#FFFFFF")
    private val dimText = Color.parseColor("#8FA7BC")

    /** Selected non-face control, or null when nothing / the face group is selected. */
    var selected: ControlType? = null
        private set

    /** True when the grouped A/B/X/Y box is selected. */
    var faceGroupSelected: Boolean = false
        private set

    /** Human-readable selection for the side panel; null when nothing is selected. */
    val selectionName: String?
        get() = when {
            faceGroupSelected -> "Face Buttons (A/B/X/Y)"
            else -> selected?.displayName
        }

    val hasSelection: Boolean
        get() = faceGroupSelected || selected != null

    /** Fired when a drag or resize gesture finishes changing the layout. */
    var onChanged: (() -> Unit)? = null

    /** Fired when the selection changes (null when deselected). */
    var onSelectionChanged: ((String?) -> Unit)? = null

    private var mode = 0 // 0 = none, 1 = move control, 2 = resize control, 3 = move face group, 4 = resize face group
    private var dragOffX = 0f
    private var dragOffY = 0f
    private var downX = 0f
    private var downY = 0f
    private var dragging = false
    private var moved = false

    // Snapshot of the face cluster at gesture start so group transforms are drift-free.
    private var groupStartNorm: RectF? = null
    private val childStartNorm = mutableMapOf<ControlType, RectF>()

    init {
        isClickable = true
        isFocusable = true
        loadLayout(emptyMap())
    }

    // ── Public API ──

    fun loadLayout(custom: Map<ControlType, CustomRect>) {
        norm.clear()
        for (ctrl in ALL_CONTROLS) {
            val def = GamepadView.DEFAULT_LAYOUT[ctrl] ?: continue
            val c = custom[ctrl]
            val rect = if (c != null && c.w > 0f && c.h > 0f) {
                val x = c.x.coerceIn(0f, 1f - MIN_W)
                val y = c.y.coerceIn(0f, 1f - MIN_H)
                RectF(
                    x,
                    y,
                    x + c.w.coerceIn(MIN_W, 1f - x),
                    y + c.h.coerceIn(MIN_H, 1f - y)
                )
            } else {
                RectF(def.x, def.y, def.x + def.w, def.y + def.h)
            }
            norm[ctrl] = rect
        }
        clearSelection(notify = true)
        groupStartNorm = null
        childStartNorm.clear()
        recomputePx()
        invalidate()
    }

    fun exportLayout(): Map<ControlType, CustomRect> {
        val out = linkedMapOf<ControlType, CustomRect>()
        for (ctrl in ALL_CONTROLS) {
            val r = norm[ctrl] ?: continue
            out[ctrl] = CustomRect(
                round4(r.left),
                round4(r.top),
                round4(r.width()),
                round4(r.height())
            )
        }
        return out
    }

    fun resetAll() {
        loadLayout(emptyMap())
        onChanged?.invoke()
        invalidate()
    }

    /** Resets the selected control, or all four face buttons when the group box is selected. */
    fun resetSelected(): Boolean {
        if (faceGroupSelected) {
            var resetAny = false
            for (ctrl in FACE_CONTROLS) {
                if (resetToDefault(ctrl)) resetAny = true
            }
            if (!resetAny) return false
            recomputePx()
            invalidate()
            onChanged?.invoke()
            return true
        }
        val ctrl = selected ?: return false
        if (!resetToDefault(ctrl)) return false
        recomputePx()
        invalidate()
        onChanged?.invoke()
        return true
    }

    private fun resetToDefault(ctrl: ControlType): Boolean {
        val r = norm[ctrl] ?: return false
        val def = GamepadView.DEFAULT_LAYOUT[ctrl] ?: return false
        r.set(def.x, def.y, def.x + def.w, def.y + def.h)
        return true
    }

    private fun round4(v: Float): Float = (v * 10000f).roundToInt() / 10000f

    // ── Selection helpers ──

    private fun clearSelection(notify: Boolean) {
        val hadSelection = selected != null || faceGroupSelected
        selected = null
        faceGroupSelected = false
        if (notify && hadSelection) onSelectionChanged?.invoke(null)
    }

    private fun selectControl(ctrl: ControlType) {
        if (selected == ctrl && !faceGroupSelected) return
        selected = ctrl
        faceGroupSelected = false
        onSelectionChanged?.invoke(selectionName)
    }

    private fun selectFaceGroup() {
        if (faceGroupSelected) return
        selected = null
        faceGroupSelected = true
        onSelectionChanged?.invoke(selectionName)
    }

    // ── Geometry ──

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        computePad(w.toFloat(), h.toFloat())
        recomputePx()
    }

    private fun computePad(w: Float, h: Float) {
        val padW = w * 0.94f
        val padH = h * 0.90f
        val left = (w - padW) / 2f
        val top = (h - padH) / 2f
        padRect.set(left, top, left + padW, top + padH)
    }

    private fun recomputePx() {
        px.clear()
        if (padRect.isEmpty) return
        for (ctrl in ALL_CONTROLS) {
            val n = norm[ctrl] ?: continue
            px[ctrl] = RectF(
                padRect.left + n.left * padRect.width(),
                padRect.top + n.top * padRect.height(),
                padRect.left + n.right * padRect.width(),
                padRect.top + n.bottom * padRect.height()
            )
        }
    }

    /** Combined normalized bounds of A/B/X/Y. */
    private fun faceGroupNorm(out: RectF): RectF? {
        var first = true
        for (ctrl in FACE_CONTROLS) {
            val r = norm[ctrl] ?: continue
            if (first) {
                out.set(r)
                first = false
            } else {
                out.union(r)
            }
        }
        return if (first) null else out
    }

    /** Pixel bounds of the visible face-button group box (cluster + padding). */
    private fun faceGroupBox(): RectF? {
        var out: RectF? = null
        for (ctrl in FACE_CONTROLS) {
            val r = px[ctrl] ?: continue
            if (out == null) {
                out = RectF(r)
            } else {
                out.union(r)
            }
        }
        out?.inset(-groupPadPx, -groupPadPx)
        return out
    }

    // ── Drawing ──

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (padRect.isEmpty) {
            computePad(w, h)
            recomputePx()
        }

        paint.shader = null
        paint.pathEffect = null
        paint.style = Paint.Style.FILL
        paint.color = bg
        canvas.drawRect(0f, 0f, w, h, paint)

        // Panel
        val radius = 22f * density
        paint.shader = LinearGradient(
            0f, padRect.top, 0f, padRect.bottom,
            panelTop, panelBottom, Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(padRect, radius, radius, paint)
        paint.shader = null
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1.5f * density
        paint.color = border
        canvas.drawRoundRect(padRect, radius, radius, paint)

        // Group box behind controls
        drawFaceGroupBox(canvas)

        // Draw all non-selected first, selected last (on top).
        val ordered = ArrayList<ControlType>(ALL_CONTROLS.size)
        for (ctrl in ALL_CONTROLS) if (ctrl != selected) ordered.add(ctrl)
        selected?.let { ordered.add(it) }

        for (ctrl in ordered) {
            val r = px[ctrl] ?: continue
            val isSelected = !faceGroupSelected && ctrl == selected
            val inSelectedGroup = faceGroupSelected && ctrl in FACE_SET
            drawControl(canvas, ctrl, r, isSelected, inSelectedGroup)
        }

        // Group resize handle on top of everything
        if (faceGroupSelected) {
            faceGroupBox()?.let { drawHandle(canvas, it.right, it.bottom) }
        }
    }

    private fun drawFaceGroupBox(canvas: Canvas) {
        val box = faceGroupBox() ?: return
        val radius = 16f * density

        if (faceGroupSelected) {
            paint.style = Paint.Style.FILL
            paint.color = Color.argb(
                26, Color.red(accent), Color.green(accent), Color.blue(accent)
            )
            canvas.drawRoundRect(box, radius, radius, paint)
        }

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = (if (faceGroupSelected) 2.5f else 1.4f) * density
        paint.color = if (faceGroupSelected) {
            accent
        } else {
            Color.argb(150, Color.red(structuralBorder), Color.green(structuralBorder), Color.blue(structuralBorder))
        }
        paint.pathEffect = if (faceGroupSelected) {
            null
        } else {
            DashPathEffect(floatArrayOf(9f * density, 6f * density), 0f)
        }
        canvas.drawRoundRect(box, radius, radius, paint)
        paint.pathEffect = null

        // Compact label tucked into the box's top-left margin.
        val label = if (faceGroupSelected) "FACE · DRAG" else "FACE"
        paint.style = Paint.Style.FILL
        paint.typeface = boldFace
        paint.textAlign = Paint.Align.LEFT
        paint.textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP, 8.5f, resources.displayMetrics
        )
        paint.color = if (faceGroupSelected) {
            accent
        } else {
            Color.argb(210, Color.red(dimText), Color.green(dimText), Color.blue(dimText))
        }
        val lx = box.left + 9f * density
        val baseY = box.top + 15f * density
        val maxTextW = (box.width() - 18f * density).coerceAtLeast(16f)
        val measured = paint.measureText(label)
        if (measured > maxTextW && measured > 0f) paint.textSize *= maxTextW / measured
        canvas.drawText(label, lx, baseY, paint)
    }

    private fun drawControl(
        canvas: Canvas,
        ctrl: ControlType,
        r: RectF,
        isSelected: Boolean,
        inSelectedGroup: Boolean
    ) {
        val radius = (min(r.width(), r.height()) * 0.22f).coerceIn(6f * density, 16f * density)
        val aR = Color.red(accent)
        val aG = Color.green(accent)
        val aB = Color.blue(accent)

        // Fill
        paint.style = Paint.Style.FILL
        paint.color = when {
            isSelected -> Color.argb(100, aR, aG, aB)
            inSelectedGroup -> Color.argb(38, aR, aG, aB)
            ctrl.isStick -> Color.parseColor("#1E2F48")
            ctrl.isTrigger -> Color.parseColor("#1B2C44")
            else -> surface
        }
        canvas.drawRoundRect(r, radius, radius, paint)

        // Border
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = when {
            isSelected -> 2.5f * density
            inSelectedGroup -> 2f * density
            else -> 1.5f * density
        }
        paint.color = when {
            isSelected -> accent
            inSelectedGroup -> Color.argb(190, aR, aG, aB)
            ctrl.isStick || ctrl.isTrigger -> structuralBorder
            else -> border
        }
        canvas.drawRoundRect(r, radius, radius, paint)

        // Label
        val label = when (ctrl) {
            ControlType.LEFT_STICK -> "L Stick"
            ControlType.RIGHT_STICK -> "R Stick"
            else -> ctrl.shortLabel
        }
        paint.style = Paint.Style.FILL
        paint.color = if (isSelected) accent else textColor
        paint.typeface = boldFace
        paint.textAlign = Paint.Align.CENTER
        val baseSize = min(r.height() * 0.40f, 18f * density).coerceAtLeast(7f * density)
        paint.textSize = baseSize
        val maxW = (r.width() - 8f * density).coerceAtLeast(8f)
        val measured = paint.measureText(label)
        if (measured > maxW && measured > 0f) paint.textSize = baseSize * maxW / measured
        val fm = paint.fontMetrics
        canvas.drawText(label, r.centerX(), r.centerY() - (fm.ascent + fm.descent) / 2f, paint)

        // Resize handle on the selected individual control
        if (isSelected) drawHandle(canvas, r.right, r.bottom)
    }

    private fun drawHandle(canvas: Canvas, hx: Float, hy: Float) {
        paint.style = Paint.Style.FILL
        paint.color = accent
        canvas.drawCircle(hx, hy, handleRadius, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 2f * density
        paint.color = bg
        canvas.drawCircle(hx, hy, handleRadius, paint)
        paint.style = Paint.Style.FILL
        paint.color = bg
        canvas.drawCircle(hx, hy, handleRadius * 0.32f, paint)
    }

    // ── Touch ──

    private fun controlAt(x: Float, y: Float, excludeFaces: Boolean): ControlType? {
        var best: ControlType? = null
        var bestArea = Float.MAX_VALUE
        for (ctrl in ALL_CONTROLS) {
            if (excludeFaces && ctrl in FACE_SET) continue
            val r = px[ctrl] ?: continue
            if (r.contains(x, y)) {
                val area = r.width() * r.height()
                if (area < bestArea) {
                    bestArea = area
                    best = ctrl
                }
            }
        }
        return best
    }

    private fun beginControlMove(r: RectF, x: Float, y: Float) {
        dragOffX = x - r.left
        dragOffY = y - r.top
        mode = 1
        parent?.requestDisallowInterceptTouchEvent(true)
    }

    private fun beginGroupDrag() {
        val g = faceGroupNorm(RectF()) ?: return
        groupStartNorm = RectF(g)
        childStartNorm.clear()
        for (ctrl in FACE_CONTROLS) {
            norm[ctrl]?.let { childStartNorm[ctrl] = RectF(it) }
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val x = event.x
                val y = event.y
                downX = x
                downY = y
                dragging = false
                moved = false
                mode = 0
                val groupBox = faceGroupBox()

                // 1) Resize handle of the selected face group
                if (faceGroupSelected && groupBox != null &&
                    hypot(x - groupBox.right, y - groupBox.bottom) <= 28f * density
                ) {
                    beginGroupDrag()
                    mode = 4
                    parent?.requestDisallowInterceptTouchEvent(true)
                    return true
                }

                // 2) Resize handle of the selected individual control
                val sel = selected
                if (!faceGroupSelected && sel != null) {
                    val r = px[sel]
                    if (r != null && hypot(x - r.right, y - r.bottom) <= 28f * density) {
                        mode = 2
                        parent?.requestDisallowInterceptTouchEvent(true)
                        return true
                    }
                }

                // 3) Move the selected individual control
                if (!faceGroupSelected && sel != null) {
                    val r = px[sel]
                    if (r != null && r.contains(x, y)) {
                        beginControlMove(r, x, y)
                        invalidate()
                        return true
                    }
                }

                // 4) Pick any non-face control under the finger
                val hit = controlAt(x, y, excludeFaces = true)
                if (hit != null) {
                    selectControl(hit)
                    val r = px[hit]
                    if (r != null) beginControlMove(r, x, y)
                    invalidate()
                    return true
                }

                // 5) Inside the face group box (buttons or empty space): move all four together
                if (groupBox != null && groupBox.contains(x, y)) {
                    selectFaceGroup()
                    beginGroupDrag()
                    // Offset from the logical cluster top-left, not the padded box edge,
                    // so grabbing the padding does not make the cluster jump on first move.
                    val g0 = groupStartNorm
                    if (g0 != null) {
                        dragOffX = x - (padRect.left + g0.left * padRect.width())
                        dragOffY = y - (padRect.top + g0.top * padRect.height())
                    }
                    mode = 3
                    parent?.requestDisallowInterceptTouchEvent(true)
                    invalidate()
                    return true
                }

                // 6) Empty space: deselect
                if (hasSelection) {
                    clearSelection(notify = true)
                    invalidate()
                }
            }

            MotionEvent.ACTION_MOVE -> {
                if (mode == 0) return true
                if (!dragging) {
                    if (hypot(event.x - downX, event.y - downY) < 6f * density) return true
                    dragging = true
                }
                when (mode) {
                    1 -> selected?.let { moveControl(it, event.x, event.y) }
                    2 -> selected?.let { resizeControl(it, event.x, event.y) }
                    3 -> moveFaceGroup(event.x, event.y)
                    4 -> resizeFaceGroup(event.x, event.y)
                }
            }

            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (mode != 0) {
                    val hadMoved = moved
                    mode = 0
                    moved = false
                    dragging = false
                    groupStartNorm = null
                    childStartNorm.clear()
                    parent?.requestDisallowInterceptTouchEvent(false)
                    if (hadMoved) onChanged?.invoke()
                    performClick()
                }
            }
        }
        return true
    }

    private fun moveControl(ctrl: ControlType, x: Float, y: Float) {
        val n = norm[ctrl] ?: return
        val maxX = (1f - n.width()).coerceAtLeast(0f)
        val maxY = (1f - n.height()).coerceAtLeast(0f)
        val newX = ((x - dragOffX - padRect.left) / padRect.width()).coerceIn(0f, maxX)
        val newY = ((y - dragOffY - padRect.top) / padRect.height()).coerceIn(0f, maxY)
        if (abs(newX - n.left) > 0.0005f || abs(newY - n.top) > 0.0005f) {
            n.offsetTo(newX, newY)
            moved = true
            recomputePx()
            invalidate()
        }
    }

    private fun resizeControl(ctrl: ControlType, x: Float, y: Float) {
        val n = norm[ctrl] ?: return
        val maxW = (1f - n.left).coerceAtLeast(MIN_W)
        val maxH = (1f - n.top).coerceAtLeast(MIN_H)
        val newW = ((x - padRect.left) / padRect.width() - n.left).coerceIn(MIN_W, maxW)
        val newH = ((y - padRect.top) / padRect.height() - n.top).coerceIn(MIN_H, maxH)
        if (abs(newW - n.width()) > 0.0005f || abs(newH - n.height()) > 0.0005f) {
            n.right = n.left + newW
            n.bottom = n.top + newH
            moved = true
            recomputePx()
            invalidate()
        }
    }

    /** Translates all four face buttons by the same delta, clamped to the pad bounds. */
    private fun moveFaceGroup(x: Float, y: Float) {
        val g0 = groupStartNorm ?: return
        if (childStartNorm.size < FACE_CONTROLS.size) return
        val maxX = (1f - g0.width()).coerceAtLeast(0f)
        val maxY = (1f - g0.height()).coerceAtLeast(0f)
        val newLeft = ((x - dragOffX - padRect.left) / padRect.width()).coerceIn(0f, maxX)
        val newTop = ((y - dragOffY - padRect.top) / padRect.height()).coerceIn(0f, maxY)
        val dx = newLeft - g0.left
        val dy = newTop - g0.top
        if (abs(dx) <= 0.0005f && abs(dy) <= 0.0005f) return
        for ((ctrl, c0) in childStartNorm) {
            norm[ctrl]?.set(c0.left + dx, c0.top + dy, c0.right + dx, c0.bottom + dy)
        }
        moved = true
        recomputePx()
        invalidate()
    }

    /** Scales all four face buttons and their offsets proportionally around the box's top-left. */
    private fun resizeFaceGroup(x: Float, y: Float) {
        val g0 = groupStartNorm ?: return
        if (childStartNorm.size < FACE_CONTROLS.size) return
        val minSx = FACE_CONTROLS.maxOf { MIN_W / childStartNorm.getValue(it).width() }
        val minSy = FACE_CONTROLS.maxOf { MIN_H / childStartNorm.getValue(it).height() }
        val maxSx = ((1f - g0.left) / g0.width()).coerceAtLeast(minSx)
        val maxSy = ((1f - g0.top) / g0.height()).coerceAtLeast(minSy)
        // The visible box includes padding around the cluster; subtract it so grabbing
        // the corner handle starts from the cluster's current scale without a jump.
        val padNormX = groupPadPx / padRect.width()
        val padNormY = groupPadPx / padRect.height()
        val wantW = ((x - padRect.left) / padRect.width()) - padNormX - g0.left
        val wantH = ((y - padRect.top) / padRect.height()) - padNormY - g0.top
        val sx = (wantW / g0.width()).coerceIn(minSx, maxSx)
        val sy = (wantH / g0.height()).coerceIn(minSy, maxSy)

        val cur = faceGroupNorm(RectF()) ?: return
        if (abs(g0.width() * sx - cur.width()) <= 0.0005f &&
            abs(g0.height() * sy - cur.height()) <= 0.0005f
        ) return

        for (ctrl in FACE_CONTROLS) {
            val c0 = childStartNorm.getValue(ctrl)
            val nl = g0.left + (c0.left - g0.left) * sx
            val nt = g0.top + (c0.top - g0.top) * sy
            val nw = c0.width() * sx
            val nh = c0.height() * sy
            norm[ctrl]?.set(nl, nt, nl + nw, nt + nh)
        }
        moved = true
        recomputePx()
        invalidate()
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }
}
