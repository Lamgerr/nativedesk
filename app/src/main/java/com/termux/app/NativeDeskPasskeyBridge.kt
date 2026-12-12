package com.termux.app

import android.content.Context
import android.net.LocalServerSocket
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.os.Build
import android.util.Base64
import android.util.Log
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Passkey support for desktop apps, bridged from native Android Credential
 * Manager. Linux/X11 apps cannot use Android's passkey APIs (nor is there a
 * platform authenticator they can find), so this exposes a small CTAP2
 * authenticator over a Unix socket instead:
 *
 *   socket:  $HOME/.nativedesk/passkey.sock
 *   frame:   4-byte big-endian length, then 1 command byte + CBOR parameters
 *   reply:   4-byte big-endian length, then 1 CTAP status byte + CBOR result
 *
 * Commands implemented: authenticatorInfo (0x04), makeCredential (0x01),
 * getAssertion (0x02), clientPin (0x06, correctly reported as not set).
 * Registration/assertion themselves are performed by Android Credential
 * Manager (platform passkeys / Google passkey provider), so the user sees
 * the native Android passkey sheet and keys live in the system credential
 * store — the same store Android apps use.
 */
object NativeDeskPasskeyBridge {
    private const val LOG_TAG = "NativeDeskPasskey"
    private const val CMD_MAKE_CREDENTIAL: Byte = 0x01
    private const val CMD_GET_ASSERTION: Byte = 0x02
    private const val CMD_INFO: Byte = 0x04
    private const val CMD_CLIENT_PIN: Byte = 0x06

    private const val STATUS_OK: Byte = 0x00
    private const val STATUS_INVALID_COMMAND: Byte = 0x01
    private const val STATUS_INVALID_OPTION: Byte = 0x0B
    private const val STATUS_NO_CREDENTIALS: Byte = 0x2E
    private const val STATUS_OTHER: Byte = 0x7F

    private val started = AtomicBoolean(false)
    @Volatile private var serverSocket: LocalServerSocket? = null
    @Volatile private var appContext: Context? = null

    @JvmStatic
    fun socketPath(context: Context): String =
        File(context.filesDir, "home/.nativedesk/passkey.sock").absolutePath

    @JvmStatic
    fun start(context: Context) {
        if (!started.compareAndSet(false, true)) return
        appContext = context.applicationContext
        Thread({ runServer() }, "nativedesk-passkey-server").start()
    }

    @JvmStatic
    fun stop() {
        started.set(false)
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            Log.w(LOG_TAG, "close failed", e)
        }
        serverSocket = null
    }

    @JvmStatic
    fun isAvailable(context: Context): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && started.get() && serverSocket != null

    private fun runServer() {
        val context = appContext ?: return
        val path = socketPath(context)
        val file = File(path)
        try {
            file.parentFile?.mkdirs()
            if (file.exists()) file.delete()
            // Android's LocalServerSocket binds an abstract-namespace socket
            // named by the full path string; Linux clients connect with a
            // leading NUL (same device/kernel namespace, same app UID).
            val server = LocalServerSocket(path)
            serverSocket = server
            Log.i(LOG_TAG, "Passkey socket listening at $path")
            val executor = Executors.newCachedThreadPool()
            while (started.get()) {
                val client = try {
                    server.accept()
                } catch (e: Exception) {
                    if (started.get()) Log.w(LOG_TAG, "accept failed", e)
                    break
                }
                executor.execute { handleClient(client) }
            }
        } catch (e: Exception) {
            Log.e(LOG_TAG, "Passkey socket server failed", e)
            started.set(false)
        }
    }

    private fun handleClient(client: LocalSocket) {
        try {
            val input = DataInputStream(client.inputStream)
            val output = DataOutputStream(client.outputStream)
            val length = input.readInt()
            if (length <= 0 || length > 65_536) {
                writeFrame(output, STATUS_INVALID_COMMAND, null)
                return
            }
            val payload = ByteArray(length)
            input.readFully(payload)
            val (status, result) = handleCommand(payload)
            writeFrame(output, status, result)
            output.flush()
        } catch (e: Exception) {
            Log.w(LOG_TAG, "Passkey client failed", e)
        } finally {
            try {
                client.close()
            } catch (e: Exception) {
                // ignore
            }
        }
    }

    private fun writeFrame(output: DataOutputStream, status: Byte, result: ByteArray?) {
        val body = result ?: ByteArray(0)
        output.writeInt(body.size + 1)
        output.write(status.toInt())
        output.write(body)
    }

    private fun handleCommand(payload: ByteArray): Pair<Byte, ByteArray?> {
        if (payload.isEmpty()) return STATUS_INVALID_COMMAND to null
        val command = payload[0]
        val params: Map<Any?, Any?> = if (payload.size > 1) {
            try {
                @Suppress("UNCHECKED_CAST")
                NativeDeskCbor.decode(payload, NativeDeskCbor.Cursor(1)) as? Map<Any?, Any?>
                    ?: emptyMap()
            } catch (e: Exception) {
                Log.w(LOG_TAG, "Bad CBOR params", e)
                return STATUS_INVALID_OPTION to null
            }
        } else {
            emptyMap()
        }
        return try {
            when (command) {
                CMD_INFO -> STATUS_OK to NativeDeskCbor.encode(authenticatorInfo())
                CMD_CLIENT_PIN -> STATUS_INVALID_COMMAND to null
                CMD_MAKE_CREDENTIAL -> makeCredential(params)
                CMD_GET_ASSERTION -> getAssertion(params)
                else -> STATUS_INVALID_COMMAND to null
            }
        } catch (e: Exception) {
            Log.e(LOG_TAG, "CTAP command ${command} failed", e)
            STATUS_OTHER to null
        }
    }

    private fun authenticatorInfo(): Map<Long, Any> {
        val options = LinkedHashMap<String, Any>()
        options["rk"] = true
        options["uv"] = true
        val algorithm = LinkedHashMap<String, Any>()
        algorithm["type"] = "public-key"
        algorithm["alg"] = -7L
        val info = LinkedHashMap<Long, Any>()
        info[0x01L] = listOf("U2F_V2", "FIDO_2_1")
        info[0x02L] = emptyList<String>()
        info[0x03L] = ByteArray(16) // zero AAGUID: platform authenticator via Android
        info[0x04L] = options
        info[0x05L] = 4096L
        info[0x09L] = listOf(algorithm)
        return info
    }

    // ------------------------------------------------------------ credential

    private fun makeCredential(params: Map<Any?, Any?>): Pair<Byte, ByteArray?> {
        val context = appContext ?: return STATUS_OTHER to null
        val clientDataHash = params.longKey(0x01L) as? ByteArray ?: return STATUS_INVALID_OPTION to null
        val rp = params.longKey(0x02L) as? Map<*, *> ?: return STATUS_INVALID_OPTION to null
        val user = params.longKey(0x03L) as? Map<*, *> ?: return STATUS_INVALID_OPTION to null
        val credentialParams = params.longKey(0x04L) as? List<*> ?: emptyList<Any>()

        val request = JSONObject()
        request.put("challenge", base64Url(clientDataHash))
        request.put("rp", JSONObject()
            .put("id", rp["id"] as? String ?: "")
            .put("name", rp["name"] as? String ?: rp["id"] as? String ?: ""))
        val userJson = JSONObject().put("id", base64Url(user.longKey(0x01L) as? ByteArray ?: ByteArray(0)))
        (user.longKey(0x02L) as? String)?.let { userJson.put("name", it) }
        (user.longKey(0x03L) as? String)?.let { userJson.put("displayName", it) }
        request.put("user", userJson)

        val pubKeyParams = JSONArray()
        for (entry in credentialParams) {
            val map = entry as? Map<*, *> ?: continue
            val alg = (map.longKey(0x03L) as? Number)?.toLong() ?: -7L
            pubKeyParams.put(JSONObject().put("type", "public-key").put("alg", alg))
        }
        if (pubKeyParams.length() == 0)
            pubKeyParams.put(JSONObject().put("type", "public-key").put("alg", -7))
        request.put("pubKeyCredParams", pubKeyParams)

        val options = params.longKey(0x07L) as? Map<*, *>
        val selection = JSONObject()
        selection.put("residentKey", if (options?.get("rk") == true) "required" else "preferred")
        selection.put("userVerification", if (options?.get("uv") == true) "required" else "preferred")
        request.put("authenticatorSelection", selection)

        val exclude = params.longKey(0x05L) as? List<*>
        if (exclude != null && exclude.isNotEmpty()) {
            val excluded = JSONArray()
            for (entry in exclude) {
                val map = entry as? Map<*, *> ?: continue
                val idBytes = map.longKey(0x01L) as? ByteArray ?: continue
                excluded.put(JSONObject().put("id", base64Url(idBytes)).put("type", "public-key"))
            }
            request.put("excludeCredentials", excluded)
        }
        request.put("attestation", "none")

        val credentialRequest = CreatePublicKeyCredentialRequest(request.toString())
        val responseJson = runBlocking {
            val manager = CredentialManager.create(context)
            val created = manager.createCredential(context, credentialRequest)
            (created as? CreatePublicKeyCredentialResponse)?.registrationResponseJson
                ?: return@runBlocking null
        } ?: return STATUS_OTHER to null

        val attestationObjectB64 = extractField(responseJson, "attestationObject") ?: return STATUS_OTHER to null
        val attestationBytes = base64UrlDecode(attestationObjectB64) ?: return STATUS_OTHER to null
        val attestation = NativeDeskCbor.decode(attestationBytes, NativeDeskCbor.Cursor(0)) as? Map<*, *>
            ?: return STATUS_OTHER to null
        val result = LinkedHashMap<Long, Any>()
        result[0x01L] = attestation.longKey(0x01L) ?: "none"
        result[0x02L] = attestation.longKey(0x02L) ?: ByteArray(0)
        result[0x03L] = attestation.longKey(0x03L) ?: emptyMap<String, Any>()
        return STATUS_OK to NativeDeskCbor.encode(result)
    }

    private fun getAssertion(params: Map<Any?, Any?>): Pair<Byte, ByteArray?> {
        val context = appContext ?: return STATUS_OTHER to null
        val rpId = params.longKey(0x01L) as? String ?: return STATUS_INVALID_OPTION to null
        val clientDataHash = params.longKey(0x02L) as? ByteArray ?: return STATUS_INVALID_OPTION to null
        val allowCredentials = params.longKey(0x03L) as? List<*>
        val options = params.longKey(0x05L) as? Map<*, *>

        val request = JSONObject()
        request.put("challenge", base64Url(clientDataHash))
        request.put("rpId", rpId)
        if (allowCredentials != null && allowCredentials.isNotEmpty()) {
            val allowed = JSONArray()
            for (entry in allowCredentials) {
                val map = entry as? Map<*, *> ?: continue
                val idBytes = map.longKey(0x01L) as? ByteArray ?: continue
                allowed.put(JSONObject().put("id", base64Url(idBytes)).put("type", "public-key"))
            }
            request.put("allowCredentials", allowed)
        }
        request.put("userVerification", if (options?.get("uv") == true) "required" else "preferred")

        val option = GetPublicKeyCredentialOption(request.toString())
        val getRequest = GetCredentialRequest.Builder().addCredentialOption(option).build()
        val responseJson: String = try {
            runBlocking {
                val manager = CredentialManager.create(context)
                val result = manager.getCredential(context, getRequest)
                val credential = result.credential as? PublicKeyCredential ?: return@runBlocking null
                credential.authenticationResponseJson
            } ?: return STATUS_OTHER to null
        } catch (e: Exception) {
            if (e.javaClass.simpleName.contains("NoCredential")) return STATUS_NO_CREDENTIALS to null
            throw e
        }

        val credentialIdB64 = extractField(responseJson, "rawId")
            ?: extractField(responseJson, "credentialId")
            ?: extractField(responseJson, "id")
            ?: return STATUS_OTHER to null
        val authenticatorData = extractField(responseJson, "authenticatorData")?.let { base64UrlDecode(it) }
            ?: return STATUS_OTHER to null
        val signature = extractField(responseJson, "signature")?.let { base64UrlDecode(it) }
            ?: return STATUS_OTHER to null
        val credentialId = base64UrlDecode(credentialIdB64) ?: return STATUS_OTHER to null

        val credentialDescriptor = LinkedHashMap<String, Any>()
        credentialDescriptor["id"] = credentialId
        credentialDescriptor["type"] = "public-key"
        val result = LinkedHashMap<Long, Any>()
        result[0x01L] = credentialDescriptor
        result[0x02L] = authenticatorData
        result[0x03L] = signature
        extractField(responseJson, "userHandle")?.let { handle ->
            base64UrlDecode(handle)?.let { result[0x04L] = it }
        }
        return STATUS_OK to NativeDeskCbor.encode(result)
    }

    // --------------------------------------------------------------- helpers

    private fun Map<*, *>.longKey(key: Long): Any? = this[key]

    private fun base64Url(bytes: ByteArray): String =
        Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun base64UrlDecode(value: String): ByteArray? {
        val padded = value.trim() + "=".repeat((4 - value.trim().length % 4) % 4)
        return try {
            Base64.decode(padded, Base64.URL_SAFE or Base64.NO_WRAP)
        } catch (e: Exception) {
            null
        }
    }

    /** Finds a field either at the top level or inside the nested "response" object. */
    private fun extractField(json: String, field: String): String? {
        val root = JSONObject(json)
        root.optString(field).takeIf { it.isNotEmpty() }?.let { return it }
        val nested = root.optJSONObject("response") ?: return null
        return nested.optString(field).takeIf { it.isNotEmpty() }
    }
}
