package com.temzit.gallery

import com.temzit.gallery.data.media.Lens
import com.temzit.gallery.data.media.LensSignature
import com.temzit.gallery.data.media.SelfieRule
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelfieRuleTest {
    // Xiaomi 11T style: one front lens f/2.5, rear f/1.8 (main), f/2.2 (ultra wide), f/2.4 (macro).
    private val sig = LensSignature(
        front = listOf(Lens(2.5f, 2.7f)),
        rear = listOf(Lens(1.8f, 5.4f), Lens(2.2f, 1.9f), Lens(2.4f, 4.1f))
    )
    private val model = "2107113SG"

    @Test fun frontLensPhotoIsSelfie() = assertTrue(SelfieRule.isFront(model, model, 2.5, 2.7, sig))
    @Test fun frontLensWithoutFocalIsSelfie() = assertTrue(SelfieRule.isFront(model, model, 2.5, -1.0, sig))
    @Test fun rearMainIsNot() = assertFalse(SelfieRule.isFront(model, model, 1.8, 5.4, sig))
    @Test fun rearMacroIsNot() = assertFalse(SelfieRule.isFront(model, model, 2.4, 4.1, sig))
    @Test fun otherPhoneModelIsNot() = assertFalse(SelfieRule.isFront("SM-G991B", model, 2.5, 2.7, sig))
    @Test fun missingExifIsNot() {
        assertFalse(SelfieRule.isFront(null, model, 2.5, 2.7, sig))
        assertFalse(SelfieRule.isFront(model, model, -1.0, -1.0, sig))
    }
    @Test fun sameApertureOnRearWithMatchingFocalIsAmbiguous() {
        val clash = LensSignature(listOf(Lens(2.0f, 3.0f)), listOf(Lens(2.0f, 3.1f)))
        assertFalse(SelfieRule.isFront(model, model, 2.0, 3.0, clash))
    }
}
