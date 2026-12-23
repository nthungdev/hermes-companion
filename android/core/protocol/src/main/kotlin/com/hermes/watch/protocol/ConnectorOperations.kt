package com.hermes.watch.protocol

/** A connector's state as one chat sees it. The order is how useful a row is to someone checking. */
enum class ConnectorStatus { CONNECTED, PENDING, EXPIRED, FAILED, NOT_CONNECTED, TURNED_OFF, UNKNOWN }

/**
 * A connector and its state. The gateway's row also carries a free-text status reason and tool names,
 * which can name accounts or addresses, so neither is read.
 */
data class GatewayConnector(val name: String, val status: ConnectorStatus)

/**
 * [available] is false when the chat has no connector tools. [connectors] is empty then. [hidden]
 * counts the listed connectors left out because their names are not slugs, so no list looks complete
 * when it is not.
 */
data class SessionConnectorStatus(val available: Boolean, val connectors: List<GatewayConnector>, val hidden: Int = 0)

/**
 * The read-only part of the connector calls. Implementations check [GatewayFeature.CONNECTORS_LIST]
 * and send only `connectors.list` with a session owner: nothing here connects, links, authorizes,
 * renames or removes an account.
 */
interface ConnectorOperations {
    /** The connectors of the live session [sessionId]. Failure text is never the gateway's own. */
    suspend fun listConnectors(sessionId: String): GatewayOpResult<SessionConnectorStatus> = GatewayOpResult.Unavailable
}
