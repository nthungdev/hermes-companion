package com.hermes.watch.ui.common

import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.wear.compose.foundation.lazy.TransformingLazyColumnItemScrollProgress
import androidx.wear.compose.material3.lazy.ResponsiveTransformationSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [35])
class ScreenListTransformationSpecTest {
    private val default = ResponsiveTransformationSpec.largeScreen()
    private val spec = ScreenListTransformationSpec(default)

    @Test
    fun opaqueRowKeepsClippingWithoutAnOffscreenBuffer() {
        val progress = TransformingLazyColumnItemScrollProgress(0.42f, 0.58f)
        val container = GraphicsLayerScope().apply {
            with(spec) { applyContainerTransformation(progress) }
        }
        val content = GraphicsLayerScope().apply {
            with(spec) { applyContentTransformation(progress) }
        }

        for (layer in listOf(container, content)) {
            assertEquals(1f, layer.alpha, 0f)
            assertEquals(CompositingStrategy.Auto, layer.compositingStrategy)
            assertTrue(layer.clip)
        }
    }

    @Test
    fun wrapperPreservesValueEqualityForComposeSkipping() {
        assertEquals(ScreenListTransformationSpec(default), spec)
        assertEquals(default.hashCode(), spec.hashCode())
    }

    @Test
    fun fadingRowKeepsItsOffscreenBlendingAndSize() {
        val progress = TransformingLazyColumnItemScrollProgress(0f, 0.16f)
        val defaultContainer = GraphicsLayerScope().apply {
            with(default) { applyContainerTransformation(progress) }
        }
        val defaultContent = GraphicsLayerScope().apply {
            with(default) { applyContentTransformation(progress) }
        }
        val container = GraphicsLayerScope().apply {
            with(spec) { applyContainerTransformation(progress) }
        }
        val content = GraphicsLayerScope().apply {
            with(spec) { applyContentTransformation(progress) }
        }

        assertEquals(CompositingStrategy.Offscreen, container.compositingStrategy)
        assertEquals(CompositingStrategy.Offscreen, content.compositingStrategy)
        assertEquals(defaultContainer.alpha, container.alpha, 0f)
        assertEquals(defaultContent.alpha, content.alpha, 0f)
        assertEquals(defaultContainer.scaleX, container.scaleX, 0f)
        assertEquals(defaultContainer.scaleY, container.scaleY, 0f)
        assertEquals(default.getTransformedHeight(72, progress), spec.getTransformedHeight(72, progress))
    }
}
