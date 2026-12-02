/*
 * Copyright (c) 2026 AppWizz Kai
 *
 * SPDX-License-Identifier: BSD-2-Clause
 */

package org.ladybird.android

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import org.mozilla.geckoview.Autocomplete
import java.io.File
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Saved logins for GeckoView's Autocomplete API.
 *
 * Passwords are encrypted with an AES-256/GCM key held in the Android
 * Keystore (hardware-backed where available); the ciphertext lives in a
 * private app file. This is the platform's standard credential-storage
 * mechanism — no home-grown cryptography. Storage is keyed by
 * (origin, username); saving an existing pair replaces its password.
 */
class LoginStore(context: Context) {

    private val file = File(context.filesDir, "logins.bin")
    private val lock = Any()

    private data class Record(
        val guid: String,
        val origin: String,
        val formActionOrigin: String?,
        val httpRealm: String?,
        val username: String,
        val password: String
    )

    fun fetch(domain: String?): Array<Autocomplete.LoginEntry> = synchronized(lock) {
        readAll()
            .filter { domain == null || it.origin.contains(domain) || domain.contains(it.origin) }
            .map { it.toEntry() }
            .toTypedArray()
    }

    fun fetchAll(): Array<Autocomplete.LoginEntry> = fetch(null)

    fun save(entry: Autocomplete.LoginEntry) = synchronized(lock) {
        val records = readAll().toMutableList()
        val index = records.indexOfFirst {
            it.origin == entry.origin && it.username == entry.username
        }
        val record = Record(
            guid = entry.guid ?: UUID.randomUUID().toString(),
            origin = entry.origin,
            formActionOrigin = entry.formActionOrigin,
            httpRealm = entry.httpRealm,
            username = entry.username,
            password = entry.password
        )
        if (index >= 0) records[index] = record else records.add(record)
        writeAll(records)
    }

    private fun Record.toEntry(): Autocomplete.LoginEntry =
        Autocomplete.LoginEntry.Builder()
            .guid(guid)
            .origin(origin)
            .formActionOrigin(formActionOrigin)
            .httpRealm(httpRealm)
            .username(username)
            .password(password)
            .build()

    private fun readAll(): List<Record> {
        if (!file.exists()) return emptyList()
        return try {
            val json = JSONArray(decrypt(file.readBytes()).decodeToString())
            List(json.length()) { i ->
                val obj = json.getJSONObject(i)
                Record(
                    guid = obj.getString("guid"),
                    origin = obj.getString("origin"),
                    formActionOrigin = obj.optString("formActionOrigin").ifEmpty { null },
                    httpRealm = obj.optString("httpRealm").ifEmpty { null },
                    username = obj.getString("username"),
                    password = obj.getString("password")
                )
            }
        } catch (e: Exception) {
            Log.e(TAG, "Could not read saved logins", e)
            emptyList()
        }
    }

    private fun writeAll(records: List<Record>) {
        val json = JSONArray()
        for (record in records) {
            json.put(JSONObject().apply {
                put("guid", record.guid)
                put("origin", record.origin)
                put("formActionOrigin", record.formActionOrigin ?: "")
                put("httpRealm", record.httpRealm ?: "")
                put("username", record.username)
                put("password", record.password)
            })
        }
        file.writeBytes(encrypt(json.toString().encodeToByteArray()))
    }

    // --- Android Keystore AES/GCM ---

    private fun secretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val body = cipher.doFinal(plain)
        // File format: base64(iv) + ":" + base64(ciphertext)
        return (Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" +
            Base64.encodeToString(body, Base64.NO_WRAP)).encodeToByteArray()
    }

    private fun decrypt(stored: ByteArray): ByteArray {
        val parts = stored.decodeToString().split(":", limit = 2)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            secretKey(),
            GCMParameterSpec(128, Base64.decode(parts[0], Base64.NO_WRAP))
        )
        return cipher.doFinal(Base64.decode(parts[1], Base64.NO_WRAP))
    }

    companion object {
        private const val TAG = "LadybirdLoginStore"
        private const val KEY_ALIAS = "ladybird-login-key"
    }
}
