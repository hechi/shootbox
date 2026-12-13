// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.inbound.http

import ch.qos.logback.classic.Level
import ch.qos.logback.classic.Logger
import ch.qos.logback.classic.spi.ILoggingEvent
import ch.qos.logback.core.read.ListAppender
import io.kotest.matchers.shouldBe
import io.ktor.client.request.get
import io.ktor.http.HttpStatusCode
import io.ktor.server.routing.get
import io.ktor.server.routing.routing
import io.ktor.server.testing.testApplication
import io.ktor.util.cio.ChannelWriteException
import io.ktor.utils.io.ClosedByteChannelException
import org.junit.jupiter.api.Test
import org.slf4j.LoggerFactory
import java.io.IOException
import java.nio.channels.ClosedChannelException

class ClientGoneTest {
    @Test
    fun `a reader who left is told from other errors, however deep the cause is`() {
        isClientGone(ClosedByteChannelException(null)) shouldBe true
        isClientGone(ChannelWriteException("Cannot write to channel", IOException("socket closed"))) shouldBe true
        isClientGone(ClosedChannelException()) shouldBe true
        isClientGone(IOException("Broken pipe")) shouldBe true
        isClientGone(IOException("Connection reset by peer")) shouldBe true
        isClientGone(
            IllegalStateException("outer", RuntimeException("middle", ClosedByteChannelException(null))),
        ) shouldBe
            true
        isClientGone(IOException("Disk full")) shouldBe false
        isClientGone(IllegalStateException("boom")) shouldBe false
        isClientGone(java.util.concurrent.CancellationException("cancelled")) shouldBe false
    }

    @Test
    fun `a reader who left is not an error in the log, and a real error still is`() {
        val logger = LoggerFactory.getLogger("app.shootbox.http") as Logger
        val appender = ListAppender<ILoggingEvent>().also { it.start() }
        logger.addAppender(appender)
        try {
            testApplication {
                application {
                    installErrorHandling()
                    routing {
                        get(
                            "/gone",
                        ) {
                            throw ClosedByteChannelException(
                                ChannelWriteException("Cannot write to channel", IOException("socket closed")),
                            )
                        }
                        get("/boom") { error("boom") }
                    }
                }
                client.get("/gone")
                appender.list.count { it.level == Level.ERROR } shouldBe 0
                client.get("/boom").status shouldBe HttpStatusCode.InternalServerError
            }
            appender.list.filter { it.level == Level.ERROR }.map { it.formattedMessage } shouldBe
                listOf("Unhandled error on GET /boom")
        } finally {
            logger.detachAppender(appender)
        }
    }
}
