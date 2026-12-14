package com.labos.platform.internal.patientpages

import io.kotest.assertions.withClue
import io.kotest.matchers.collections.shouldBeEmpty
import io.kotest.matchers.collections.shouldContainAll
import io.kotest.matchers.collections.shouldNotBeEmpty
import io.kotest.matchers.shouldBe
import org.junit.jupiter.api.Test
import org.springframework.core.io.Resource
import org.springframework.core.io.support.PathMatchingResourcePatternResolver
import java.util.Properties

/** The words of the patient pages: every language has every message, each written as Spring reads it. */
internal class PatientPageMessagesTest {
    private val bundles: Map<String, Map<String, Properties>> =
        PathMatchingResourcePatternResolver()
            .getResources("classpath*:**/patient-pages/messages*.properties")
            .groupBy { checkNotNull(it.url.path).substringBeforeLast('/') }
            .mapValues { (_, files) -> files.associate { language(it) to load(it) } }

    @Test
    fun `each bundle has English and Hindi, with the same messages`() {
        bundles.keys.shouldNotBeEmpty()
        bundles.forEach { (bundle, languages) ->
            withClue(bundle) {
                languages.keys shouldContainAll listOf("en", "hi")
                val english = languages.getValue("en").stringPropertyNames()
                languages.forEach { (language, messages) ->
                    withClue(language) { messages.stringPropertyNames() shouldBe english }
                }
            }
        }
    }

    @Test
    fun `an apostrophe is doubled exactly where the message is a pattern`() {
        val wrong =
            bundles.values.flatMap { it.values }.flatMap { messages ->
                messages.stringPropertyNames().filter { key ->
                    val text = messages.getProperty(key)
                    val pattern = ARGUMENT.containsMatchIn(text)
                    if (pattern) LONE_APOSTROPHE.containsMatchIn(text) else "''" in text
                }
            }
        wrong.shouldBeEmpty()
    }

    private fun language(file: Resource): String =
        checkNotNull(file.filename).removePrefix("messages").removeSuffix(".properties").removePrefix("_").ifEmpty { "en" }

    private fun load(file: Resource): Properties = Properties().apply { file.inputStream.reader(Charsets.UTF_8).use(::load) }

    private companion object {
        val ARGUMENT = Regex("""\{\d+}""")
        val LONE_APOSTROPHE = Regex("""(?<!')'(?!')""")
    }
}
