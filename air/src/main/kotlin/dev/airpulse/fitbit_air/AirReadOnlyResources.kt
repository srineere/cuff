package dev.airpulse.fitbit_air

import com.fitbit.goldengate.bindings.coap.CoapEndpoint
import com.fitbit.goldengate.bindings.coap.data.Method
import com.fitbit.goldengate.bindings.coap.data.OutgoingRequestBuilder
import io.reactivex.Observable
import io.reactivex.Single
import java.util.concurrent.TimeUnit

/** Fixed, source-traced GET allowlist. No arbitrary resource/write interface. */
internal object AirReadOnlyResources {
    // GETs only. ".well-known/core" is CoAP's own resource directory; a
    // band that answers it lists what it serves, which is how a firmware
    // update's new resources would show. "/settings" is read, never
    // written, here.
    private val paths = listOf("/md/606", "liveactivity", "/alarms", "/sync/status", "/.well-known/core", "/settings")

    fun probe(endpoint: CoapEndpoint): Single<Map<String, Any>> =
        Observable.fromIterable(paths).concatMapSingle { path ->
            val request = OutgoingRequestBuilder(path, Method.GET)
                .expectSuccess(false).forceNonBlockwise(true).maxResendCount(0).build()
            endpoint.responseFor(request).flatMap { response ->
                response.body.asData().map { body ->
                    mapOf<String, Any>(
                        "path" to path,
                        "responseClass" to response.responseCode.responseClass.toInt(),
                        "detail" to response.responseCode.detail.toInt(),
                        "bodyLength" to body.size,
                    ) + if (path == "/.well-known/core" && response.responseCode.responseClass.toInt() == 2) {
                        // Link format: resource names and attributes, no
                        // personal data. The point of asking.
                        mapOf("links" to body.toString(Charsets.UTF_8).take(2000))
                    } else emptyMap()
                }
            }.timeout(5, TimeUnit.SECONDS).onErrorReturn {
                // Do not expose native exception text, which can contain payloads.
                mapOf("path" to path, "errorCode" to "RESOURCE_READ_FAILED")
            }
        }.toList().map { results -> mapOf("resources" to results) }
}
