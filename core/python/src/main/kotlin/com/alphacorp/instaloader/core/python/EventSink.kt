package com.alphacorp.instaloader.core.python

/** Receives the JSON events of a running job. Called from Python, so its names are kept from R8. */
fun interface EventSink {
    fun emit(json: String)
}

/**
 * A named public class rather than a lambda: Python looks methods up on the object's own class,
 * and the classes generated for lambdas are not public.
 */
class ForwardingEventSink(private val onEvent: (String) -> Unit) : EventSink {
    override fun emit(json: String) = onEvent(json)
}
