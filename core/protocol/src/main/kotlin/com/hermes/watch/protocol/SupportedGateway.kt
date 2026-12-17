package com.hermes.watch.protocol

/**
 * A Hermes server version's numeric core, `major.minor.patch`. A leading `v` and a pre-release or
 * build suffix after `-` or `+` (`-rc.1`, `+abc`, `-demo`) are ignored, so `1.0.3-rc.1` compares equal to `1.0.3`. A
 * missing minor or patch counts as 0.
 */
data class ServerVersion(val major: Int, val minor: Int, val patch: Int) : Comparable<ServerVersion> {
    override fun compareTo(other: ServerVersion): Int =
        compareValuesBy(this, other, ServerVersion::major, ServerVersion::minor, ServerVersion::patch)

    override fun toString(): String = "$major.$minor.$patch"

    companion object {
        private val pattern = Regex("""^[vV]?(\d{1,9})(?:\.(\d{1,9}))?(?:\.(\d{1,9}))?(?:[-+][0-9A-Za-z.+-]*)?$""")

        /** Null when [raw] is null, blank or does not start with a version number. */
        fun parse(raw: String?): ServerVersion? {
            val match = pattern.matchEntire(raw?.trim() ?: return null) ?: return null
            val (major, minor, patch) = match.destructured
            return ServerVersion(major.toInt(), minor.toIntOrNull() ?: 0, patch.toIntOrNull() ?: 0)
        }
    }
}

/**
 * The gateways this app supports: the `hermes-gateway-v1` protocol and a server version from
 * [MINIMUM] up to but not including [FIRST_UNSUPPORTED]. The app refuses an unknown protocol, an
 * older version and a new major version. It connects to a newer minor or patch version than
 * [TESTED] with a warning.
 */
object SupportedGateway {
    /** The WebSocket subprotocol and `gateway.ready` protocol the app speaks. */
    const val PROTOCOL = "hermes-gateway-v1"

    val MINIMUM = ServerVersion(1, 0, 3)

    /** The newest version the app was built and tested against. */
    val TESTED = ServerVersion(1, 0, 3)

    val FIRST_UNSUPPORTED = ServerVersion(2, 0, 0)

    /** The supported range in words, for error messages. */
    val RANGE: String = "$MINIMUM up to ${FIRST_UNSUPPORTED.major}.${FIRST_UNSUPPORTED.minor}"

    /** Longest version string kept for messages; the gateway controls it. */
    private const val MAX_VERSION_CHARS = 40

    /**
     * Checks a server version as `/api/status`, `/health` or `gateway.ready` reports it. The string
     * kept for messages loses control characters and is cut to [MAX_VERSION_CHARS].
     */
    fun checkVersion(serverVersion: String?): GatewayCompatibility {
        val raw = serverVersion?.filterNot { it.isISOControl() }?.trim()?.take(MAX_VERSION_CHARS)?.takeIf { it.isNotEmpty() }
            ?: return GatewayCompatibility.Unverified(null, "the gateway did not report its version")
        val version = ServerVersion.parse(raw)
            ?: return GatewayCompatibility.Unverified(raw, "the gateway reported an unreadable version")
        return when {
            version < MINIMUM -> GatewayCompatibility.Unsupported(raw, null, GatewayCompatibility.Unsupported.Reason.TOO_OLD)
            version >= FIRST_UNSUPPORTED ->
                GatewayCompatibility.Unsupported(raw, null, GatewayCompatibility.Unsupported.Reason.NEW_MAJOR)
            version > TESTED -> GatewayCompatibility.Newer(raw)
            else -> GatewayCompatibility.Supported(raw)
        }
    }

    /** Checks the protocol the gateway accepted. A null [protocol] means the gateway did not say. */
    fun checkProtocol(protocol: String?, serverVersion: String? = null): GatewayCompatibility.Unsupported? =
        if (protocol == null || protocol == PROTOCOL) {
            null
        } else {
            GatewayCompatibility.Unsupported(serverVersion, protocol, GatewayCompatibility.Unsupported.Reason.UNKNOWN_PROTOCOL)
        }
}

/** The result of checking a gateway against [SupportedGateway]. */
sealed interface GatewayCompatibility {
    /** The version string the gateway reported, or null. */
    val serverVersion: String?

    /** A note to show next to a working connection, or null when there is nothing to say. */
    val warning: String?

    /** In range and no newer than [SupportedGateway.TESTED]. */
    data class Supported(override val serverVersion: String) : GatewayCompatibility {
        override val warning: String? get() = null
    }

    /** A newer minor or patch version: the app connects and warns. */
    data class Newer(override val serverVersion: String) : GatewayCompatibility {
        override val warning: String
            get() = "Hermes $serverVersion is newer than ${SupportedGateway.TESTED}, the version this app was " +
                "tested with. Some features may not work."
    }

    /** The version could not be read before connecting, and no transport reported one: connect and warn. */
    data class Unverified(override val serverVersion: String?, val reason: String) : GatewayCompatibility {
        override val warning: String
            get() = "Could not check the Hermes version: $reason. This app supports ${SupportedGateway.RANGE}."
    }

    /** The app refuses to connect. [protocol] is set only for [Reason.UNKNOWN_PROTOCOL]. */
    data class Unsupported(
        override val serverVersion: String?,
        val protocol: String?,
        val reason: Reason,
    ) : GatewayCompatibility {
        enum class Reason { UNKNOWN_PROTOCOL, TOO_OLD, NEW_MAJOR }

        override val warning: String? get() = null

        /** What the user reads: what is wrong and what to update. */
        val message: String
            get() = when (reason) {
                Reason.UNKNOWN_PROTOCOL ->
                    "This gateway speaks $protocol, which this app does not support. Update the app."
                Reason.TOO_OLD ->
                    "Hermes $serverVersion is too old for this app. Update the gateway to " +
                        "${SupportedGateway.MINIMUM} or later."
                Reason.NEW_MAJOR ->
                    "Hermes $serverVersion is not supported yet. This app supports ${SupportedGateway.RANGE}. " +
                        "Update the app."
            }

        fun toException(): GatewayException.Unsupported = GatewayException.Unsupported(this)
    }
}
