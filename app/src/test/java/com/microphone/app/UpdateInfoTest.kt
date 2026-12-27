package com.microphone.app

import com.microphone.app.updates.UPDATE_CERT_SHA256
import com.microphone.app.updates.UPDATE_REPO
import com.microphone.app.updates.UpdateInfo
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UpdateInfoTest {
    @Test
    fun parsesNewerValidRelease() {
        val json = JSONObject().apply {
            put("packageName", "com.microphone.app")
            put("versionName", "1.0.1")
            put("versionCode", 2)
            put("minSdk", 26)
            put("size", 1024L * 1024L * 5)
            put("apkUrl", "${UPDATE_REPO}download/v1.0.1/Microphone-1.0.1.apk")
            put("sha256", "a".repeat(64))
            put("certificateSha256", UPDATE_CERT_SHA256)
            put("changelog", "ru notes")
            put("changelogs", JSONObject().apply {
                put("ru", "ru notes")
                put("tg", "tg notes")
                put("en", "en notes")
            })
        }.toString()
        val info = UpdateInfo.parse(json)!!
        assertEquals("1.0.1", info.versionName)
        assertEquals(2L, info.versionCode)
    }

    @Test
    fun ignoresSameVersion() {
        val json = JSONObject().apply {
            put("packageName", "com.microphone.app")
            put("versionName", "1.0.0")
            put("versionCode", 1)
            put("minSdk", 26)
            put("size", 1024L)
            put("apkUrl", "${UPDATE_REPO}download/v1.0.0/Microphone-1.0.0.apk")
            put("sha256", "b".repeat(64))
            put("certificateSha256", UPDATE_CERT_SHA256)
        }.toString()
        assertNull(UpdateInfo.parse(json))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsWrongCertificate() {
        val json = JSONObject().apply {
            put("packageName", "com.microphone.app")
            put("versionName", "2.0.0")
            put("versionCode", 5)
            put("minSdk", 26)
            put("size", 1024L)
            put("apkUrl", "${UPDATE_REPO}download/v2.0.0/Microphone-2.0.0.apk")
            put("sha256", "c".repeat(64))
            put("certificateSha256", "0".repeat(64))
        }.toString()
        UpdateInfo.parse(json)
    }
}
