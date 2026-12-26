package top.minjer.voiceplayer

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.StateListAnimator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView

private val settle = PathInterpolator(.2f, .7f, .2f, 1f)

internal fun View.pressFeedback(scale: Float) {
    fun resize(to: Float, ms: Long) = ObjectAnimator.ofPropertyValuesHolder(this,
        PropertyValuesHolder.ofFloat(View.SCALE_X, to), PropertyValuesHolder.ofFloat(View.SCALE_Y, to)
    ).apply { duration = ms; interpolator = settle }
    stateListAnimator = StateListAnimator().apply {
        addState(intArrayOf(android.R.attr.state_pressed, android.R.attr.state_enabled), resize(scale, 90))
        addState(intArrayOf(), resize(1f, 150))
    }
}

internal fun View.chapterMotion(forward: Boolean) {
    if (!isShown || !ValueAnimator.areAnimatorsEnabled()) return
    animate().cancel()
    translationX = context.dp(if (forward) 12 else -12).toFloat()
    alpha = .35f
    animate().translationX(0f).alpha(1f).setDuration(165).setInterpolator(settle).start()
}

internal class PageHost(context: Context) : FrameLayout(context) {
    private var motion: ValueAnimator? = null
    private var afterLayout: (() -> Unit)? = null

    fun finishMotion() {
        afterLayout = null
        motion?.end()
        overlay.clear()
    }

    fun display(page: View, opening: Boolean, origin: ImageView?, destination: () -> ImageView?) {
        finishMotion()
        val old = getChildAt(0)
        if (origin != null && old != null && isShown && ValueAnimator.areAnimatorsEnabled()) {
            val start = bounds(origin)
            // 旧页只参与绘制，触摸和无障碍焦点立即交给新页。
            overlay.add(old)
            afterLayout = { transition(old, page, opening, origin, start, destination()) }
        } else {
            removeAllViews()
        }
        addView(page, MATCH, MATCH)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        val ready = afterLayout
        afterLayout = null
        ready?.invoke()
    }

    private fun bounds(cover: ImageView) = Rect(0, 0, cover.width, cover.height).also {
        offsetDescendantRectToMyCoords(cover, it)
    }

    private fun transition(old: View, page: View, opening: Boolean, origin: ImageView,
                           start: Rect, target: ImageView?) {
        val end = target?.let(::bounds)
        val image = (origin.drawable as? BitmapDrawable)?.bitmap
        val shift = context.dp(if (opening) 22 else -14)
        val animator = ValueAnimator.ofFloat(0f, 1f)
        if (image != null && target != null && end != null && !start.isEmpty && !end.isEmpty) {
            // 复用选中的封面，不截整屏。高清图解码期间先使用书架缩略图。
            if (target.drawable == null) target.setImageBitmap(image)
            val side = maxOf(start.width(), end.width())
            val cover = context.art(11).apply {
                setImageBitmap(image)
                layout(0, 0, side, side)
                pivotX = 0f
                pivotY = 0f
            }
            overlay.add(cover)
            val album = (if (opening) target else origin).parent as View
            origin.alpha = 0f
            target.alpha = 0f
            animator.addUpdateListener {
                val p = it.animatedFraction
                cover.translationX = start.left + (end.left - start.left) * p
                cover.translationY = start.top + (end.top - start.top) * p
                cover.scaleX = (start.width() + (end.width() - start.width()) * p) / side
                cover.scaleY = cover.scaleX
                // 封套临近唱片时才显露盘面。
                album.alpha = if (opening) ((p - .78f) / .22f).coerceIn(0f, 1f)
                    else (1f - 3f * p).coerceAtLeast(0f)
            }
        }
        motion = animator
        animator.duration = if (opening) 290 else 245
        animator.interpolator = settle
        animator.addUpdateListener {
            val remaining = 1f - it.animatedFraction
            old.alpha = remaining
            page.translationY = shift * remaining
        }
        animator.addListener(object : AnimatorListenerAdapter() {
            override fun onAnimationEnd(animation: Animator) {
                target?.alpha = 1f
                page.translationY = 0f
                overlay.clear()
                motion = null
            }
        })
        animator.start()
    }
}
