package org.scrctl.android.gui.data

internal sealed interface NearbyDevice {
    val engine: Engine
    val id: String
    val name: String

    data class Vnc(val server: NearbyServer) : NearbyDevice {
        override val engine = Engine.Vnc
        override val id = "vnc:${server.id}"
        override val name = server.name
    }

    data class Iphone(val udid: String, override val name: String) : NearbyDevice {
        override val engine = Engine.Xdb
        override val id = "iphone:$udid"
    }
}
