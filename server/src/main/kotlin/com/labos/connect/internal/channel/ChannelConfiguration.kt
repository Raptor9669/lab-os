package com.labos.connect.internal.channel

import com.labos.connect.internal.ConnectProperties
import com.labos.connect.internal.app.ChannelService
import com.labos.connect.internal.ca.DeviceCertificateAuthority
import com.labos.connect.internal.ca.DeviceCertificates
import com.labos.connect.protocol.Channel
import org.springframework.boot.autoconfigure.condition.ConditionalOnWebApplication
import org.springframework.boot.web.servlet.FilterRegistrationBean
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Configuration
import org.springframework.core.Ordered
import org.springframework.web.socket.config.annotation.EnableWebSocket
import org.springframework.web.socket.config.annotation.WebSocketConfigurer
import org.springframework.web.socket.config.annotation.WebSocketHandlerRegistry
import org.springframework.web.socket.server.standard.ServletServerContainerFactoryBean
import java.time.Clock

/** The Lab Connect channel (guide §11.2, ADR-042): its port, its handshake, and the devices connected to this server. */
@Configuration(proxyBeanMethods = false)
@EnableWebSocket
internal class ChannelConfiguration {
    @Bean
    fun channelConnector(
        properties: ConnectProperties,
        authority: DeviceCertificateAuthority,
        clock: Clock,
    ): ChannelConnector = ChannelConnector(properties, authority, clock)

    @Bean
    fun channelPortFilter(connector: ChannelConnector): FilterRegistrationBean<ChannelPortFilter> =
        FilterRegistrationBean(ChannelPortFilter(connector)).apply { order = Ordered.HIGHEST_PRECEDENCE }

    @Bean
    fun deviceSessions(
        channel: ChannelService,
        properties: ConnectProperties,
        clock: Clock,
    ): DeviceSessions = DeviceSessions(channel, properties, clock)

    @Bean
    fun channelHandler(
        sessions: DeviceSessions,
        channel: ChannelService,
    ): ChannelHandler = ChannelHandler(sessions, channel)

    @Bean
    fun deviceHandshake(
        properties: ConnectProperties,
        connector: ChannelConnector,
        certificates: DeviceCertificates,
        channel: ChannelService,
        clock: Clock,
    ): DeviceHandshake = DeviceHandshake(properties, connector, certificates, channel, clock)

    @Bean
    fun channelEndpoint(
        handler: ChannelHandler,
        handshake: DeviceHandshake,
    ): WebSocketConfigurer =
        WebSocketConfigurer { registry: WebSocketHandlerRegistry ->
            // Agents send no Origin; browsers can't present a device certificate.
            registry.addHandler(handler, Channel.PATH).addInterceptors(handshake)
        }

    /**
     * Messages up to the protocol's limit, and a connection that goes quiet for three heartbeats is
     * dropped. Only a server that serves the channel has the container; the demo loader has none.
     */
    @Bean
    @ConditionalOnWebApplication(type = ConditionalOnWebApplication.Type.SERVLET)
    fun channelContainer(properties: ConnectProperties): ServletServerContainerFactoryBean =
        ServletServerContainerFactoryBean().apply {
            setMaxTextMessageBufferSize(Channel.MAX_MESSAGE_BYTES)
            setMaxSessionIdleTimeout(properties.channel.offlineAfter.toMillis())
        }
}
