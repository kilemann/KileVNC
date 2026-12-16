package no.kilemann.kilevnc

import no.kilemann.kilevnc.ui.Viewport
import no.kilemann.kilevnc.ui.pointerGain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ViewportTest {
    private fun vp() = Viewport().apply { setView(1000f, 2000f); setImage(2000, 1000) }

    @Test fun pekerenAkselerererBareVedRaskeSveip() {
        assertEquals(2f, pointerGain(2f, 0.2f), 0.001f)
        assertEquals(4f, pointerGain(2f, 1.4f), 0.001f)
        assertEquals(5f, pointerGain(2f, 50f), 0.001f)
    }

    @Test fun tilpassesOgSentreres() {
        val v = vp()
        assertEquals(0.5f, v.scale, 0.001f)
        assertEquals(750f, v.top, 0.001f)
        assertEquals(1000, v.imageX(500f))
        assertEquals(500, v.imageY(1000f))
        assertFalse(v.zoomed)
    }

    @Test fun punktetUnderFingrenStårStilleVedZoom() {
        val v = vp()
        val x = v.imageX(400f)
        v.zoom(4f, 400f, 1000f)
        assertTrue(v.zoomed)
        assertEquals(x.toFloat(), v.imageX(400f).toFloat(), 1f)
    }

    @Test fun trykkUtenforBildetHavnerPåKanten() {
        val v = vp()
        assertEquals(0, v.imageY(10f))
        assertEquals(999, v.imageY(1990f))
    }

    @Test fun tastaturKrymperIkkeSkjermenILiggendeFormat() {
        val v = Viewport().apply { setFullHeight(1000f); setView(2000f, 1000f); setImage(2000, 1000) }
        v.setView(2000f, 350f)
        assertEquals(1f, v.scale, 0.001f)
        assertTrue(v.zoomed) // Bildet kan flyttes med to fingre
        v.reveal(500f, 900f)
        assertTrue(v.top + 900f in 0f..350f)
        v.showAll()
        assertEquals(0.35f, v.scale, 0.001f)
        v.setView(2000f, 1000f)
        assertEquals(1f, v.scale, 0.001f)
        assertEquals(0f, v.top, 0.001f)
    }

    @Test fun tastaturBeholderZoomMenTilpasserEllers() {
        val v = vp()
        v.setView(1000f, 1200f)
        assertEquals(350f, v.top, 0.001f)
        v.zoom(3f, 500f, 600f)
        v.setView(1000f, 900f)
        assertEquals(1.5f, v.scale, 0.001f)
    }

    @Test fun pekerenHoldesSynligIStyreplate() {
        val v = vp()
        v.zoom(4f, 0f, 1000f)
        v.reveal(1500f, 500f)
        val sx = v.left + 1500f * v.scale
        assertTrue(sx in 0f..1000f)
    }
}
