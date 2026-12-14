// SPDX-License-Identifier: AGPL-3.0-only
package app.shootbox.adapters.outbound.persistence

import app.shootbox.domain.ReviewTools
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test

class ToolsJsonTest {
    @Test
    fun `a shoot saved before colored flags existed has them on`() {
        val old =
            """{"stars":true,"colorLabels":false,"flags":true,"likes":true,"comments":true,""" +
                """"annotations":true,"clientUploads":false,"downloads":true,"approvals":true}"""
        val tools = toolsFromJson(old)
        tools.coloredFlags shouldBe true
        tools.colorLabels shouldBe false
        tools.downloads shouldBe true
    }

    @Test
    fun `the setting is kept either way`() {
        for (on in listOf(true, false)) {
            toolsFromJson(ReviewTools(coloredFlags = on).toJson()).coloredFlags shouldBe on
        }
        toolsFromJson("{}") shouldBe ReviewTools()
    }
}
