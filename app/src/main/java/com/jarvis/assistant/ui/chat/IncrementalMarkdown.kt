package com.jarvis.assistant.ui.chat

/**
 * Renders a growing answer without re-parsing all of it on every update.
 *
 * Streamed answers only grow at the end, so every block above the last blank line is final. Those blocks are rendered
 * once and kept; each update only parses the block still being written and joins it on. Cost per update stays flat
 * instead of growing with the length of the answer, which is what keeps long answers smooth.
 *
 * The finished answer (streaming = false) always goes through the normal full render, so the final text is exactly what
 * [MarkdownRenderer] produces. One instance belongs to one message row (it holds that row's cache).
 */
class IncrementalMarkdown {

    private companion object { const val TAG = "JarvisStream" }

    private var prefixSource = ""
    private var prefixOut: CharSequence = ""
    private var density = 0f
    private var accent = 0
    private var accent2 = 0
    private var emphasis = 0
    private var variant = -1

    fun reset() {
        prefixSource = ""
        prefixOut = ""
        variant = -1
    }

    /**
     * Same as [renderInternal], plus an opt-in timing line. Turn it on from a computer with
     * `adb shell setprop log.tag.JarvisStream DEBUG` and watch `adb logcat -s JarvisStream`; it costs nothing when off.
     */
    fun render(source: String, density: Float, palette: AnswerPalette.Palette, streaming: Boolean): CharSequence {
        if (!android.util.Log.isLoggable(TAG, android.util.Log.DEBUG)) return renderInternal(source, density, palette, streaming)
        val t0 = System.nanoTime()
        val out = renderInternal(source, density, palette, streaming)
        val micros = (System.nanoTime() - t0) / 1000
        android.util.Log.d(TAG, "markdown ${if (streaming) "stream" else "final "} chars=${source.length} cachedPrefix=${prefixSource.length} took=${micros}us")
        return out
    }

    private fun renderInternal(source: String, density: Float, palette: AnswerPalette.Palette, streaming: Boolean): CharSequence {
        if (!streaming) {
            reset()
            return MarkdownRenderer.render(source, density, palette)
        }
        val normalized = if (source.indexOf('\r') >= 0) source.replace("\r\n", "\n") else source
        val split = MarkdownBlocks.stableSplit(normalized)
        if (split < 0) {
            reset()
            return MarkdownRenderer.render(MarkdownBlocks.trimUnsettledTable(normalized), density, palette)
        }
        val prefix = normalized.substring(0, split)
        val tail = MarkdownBlocks.trimUnsettledTable(normalized.substring(split).trimStart('\n'))

        val sameLook = this.density == density && accent == palette.accent && accent2 == palette.accent2 &&
            emphasis == palette.emphasis && variant == palette.variant
        if (!sameLook || !prefix.startsWith(prefixSource) || prefixSource.isEmpty()) {
            // First time, a different look, or the text changed above the split: render all finished blocks once.
            prefixOut = MarkdownRenderer.render(prefix, density, palette)
            prefixSource = prefix
            this.density = density; accent = palette.accent; accent2 = palette.accent2
            emphasis = palette.emphasis; variant = palette.variant
        } else if (prefix.length > prefixSource.length) {
            // New blocks finished since last time. Keep the raw blank-line boundary so MarkdownRenderer alone owns
            // visual spacing. This avoids reintroducing phantom blank rows after the premium GapSpan rewrite.
            val delta = prefix.substring(prefixSource.length)
            if (delta.isNotBlank()) {
                prefixSource = prefix
                prefixOut = MarkdownRenderer.render(prefixSource, density, palette)
            }
        }
        return renderJoined(prefixSource, tail, density, palette)
    }

    /**
     * Renders the visible source as one markdown document so block-kind context and [GapSpan] rhythm remain identical
     * to a normal render. The settled-prefix cache still prevents split discovery and table work from growing with the
     * whole answer; more importantly, streaming can never invent a second spacing system that disagrees at completion.
     */
    private fun renderJoined(
        prefix: String,
        tail: String,
        density: Float,
        palette: AnswerPalette.Palette
    ): CharSequence {
        if (prefix.isEmpty()) return MarkdownRenderer.render(tail, density, palette)
        if (tail.isEmpty()) return prefixOut
        // Reuse the cached settled prefix so long streaming replies stay O(tail) per update instead of O(total).
        val ssb = android.text.SpannableStringBuilder(prefixOut)
        if (ssb.isNotEmpty() && ssb[ssb.length - 1] != '\n') ssb.append('\n')
        ssb.append('\n')
        ssb.append(MarkdownRenderer.render(tail, density, palette))
        return ssb
    }
}
