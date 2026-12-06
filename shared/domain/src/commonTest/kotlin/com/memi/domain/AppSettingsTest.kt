package com.memi.domain

import com.memi.domain.model.AppSettings
import kotlin.test.Test
import kotlin.test.assertFalse

class AppSettingsTest {

    @Test
    fun autoPlayTtsDefaultsOff() {
        assertFalse(AppSettings().autoPlayTts)
    }
}
