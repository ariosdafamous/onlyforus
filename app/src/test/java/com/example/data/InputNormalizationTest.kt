package com.example.data

import com.example.data.gigachat.GigaChatKeyStore
import com.example.data.yandex.YandexSessionStore
import org.junit.Assert.assertEquals
import org.junit.Test

class InputNormalizationTest {

    @Test
    fun diskFolderPath_isNormalizedToDiskRoot() {
        assertEquals(
            "disk:/OnlyForUs/shared",
            YandexSessionStore.normalizeDiskFolderPath("  disk:/OnlyForUs/shared/  "),
        )
    }

    @Test
    fun blankDiskFolderPath_usesDefaultFolder() {
        assertEquals(
            YandexSessionStore.DEFAULT_SHARED_FOLDER,
            YandexSessionStore.normalizeDiskFolderPath(" / "),
        )
    }

    @Test
    fun gigaChatAuthorizationKey_removesPrefixAndWhitespace() {
        assertEquals(
            "Abc123",
            GigaChatKeyStore.normalizeAuthKey(" Basic Ab c\n123 "),
        )
    }
}
