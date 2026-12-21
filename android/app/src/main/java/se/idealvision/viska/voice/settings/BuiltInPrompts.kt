package se.idealvision.viska.voice.settings

import java.security.MessageDigest

/**
 * Proofreading prompts that have shipped, or been handed out, as the standard. A saved "custom"
 * prompt that is really one of these is dropped, so the user follows the current standard.
 *
 * Only SHA-256 of the trimmed text is kept. Every prompt is longer than
 * [se.idealvision.viska.voice.net.Protocol.MAX_PROMPT_CHARS], so a pasted copy was cut to that
 * length when saved: each entry therefore has a second hash for the cut text. Add both hashes
 * when the standard prompt in assets/prompts changes.
 */
object BuiltInPrompts {
    private val HASHES = setOf(
        // sv, built in up to 0.9.3: full, cut
        "b256894913bab029cfbaf014cebcfc17dfd808433c51d575486b45a8a8e7300b",
        "691bc5b9c39896d9822cd5b0166367aeaf0c3e709d0b53d10883665ac062dd68",
        // en, built in up to 0.9.3
        "b104a254f5f159ab76c0aecef6ab6a673d25edb68e92fac5420acb0b95433f60",
        "09a1cdbe0d5e676e268f99e5037f6026a20e8264280029aab1c158f1fcf4007e",
        // sv, review draft v3
        "b21d556cb871546f3f52b4c7088624a472a1103685b337c4cad9be5f1a946497",
        "e06f64a62bc47684eef066ad9f992ad3916f27b1101c3b6b5fa9f2b0534dfc91",
        // en, review draft v3
        "092c9cb03235045d00c2cf411ef7e3f9fbea3ce5fe26143e7d0c46321eea5c1e",
        "5c59e3b82bb7eb0b542795fce0749df627384aa441656af7d7abde6e2815e0d5",
        // en, built in from 0.9.4
        "5fdac6143ee958b56ad05a5c9812706b70255cfe13acff461ec80e9a1e5bf29c",
        "6311d9b93e2dba4b958771e91285aa5f14866518ba162d8e3f0866f7885ff1aa",
        // sv, built in from 0.9.4
        "60f893a73d184525b762ad0483424bb17c14d9693b022eac8c2cf3c79fd40fa5",
        "efc1796362b1d0745f7c73bca04ef7cf64b8ef5d28cb302efbfc9823de6e4306",
    )

    fun isBuiltIn(prompt: String): Boolean = sha256(prompt.trim()) in HASHES

    private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}
