package dev.pcoffline.meadow.ui

import dev.pcoffline.meadow.data.ProfileState
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** When onboarding shows, and when it makes way for the next screen. */
class OnboardingTest {
    @Test
    fun `signed out, onboarding shows`() {
        assertTrue(showsOnboarding(ProfileState.SignedOut, creating = false, anonymous = false))
        assertTrue(showsOnboarding(ProfileState.SignedOut, creating = true, anonymous = false))
    }

    @Test
    fun `it stays while a garden without an email is planted, and after a failed try`() {
        assertTrue(showsOnboarding(ProfileState.Loading, creating = true, anonymous = true))
        assertTrue(showsOnboarding(ProfileState.Missing, creating = true, anonymous = true))
        assertTrue(showsOnboarding(ProfileState.Missing, creating = false, anonymous = true))
    }

    @Test
    fun `after a failed try, an account with an email and no garden goes on to plant one`() {
        assertFalse(showsOnboarding(ProfileState.Missing, creating = true, anonymous = false))
        assertFalse(showsOnboarding(ProfileState.Loading, creating = true, anonymous = false))
    }

    @Test
    fun `a garden that is on its way shows as loading`() {
        assertFalse(showsOnboarding(ProfileState.Loading, creating = false, anonymous = true))
    }
}
