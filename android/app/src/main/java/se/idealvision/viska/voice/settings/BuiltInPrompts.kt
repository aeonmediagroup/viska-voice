package se.idealvision.viska.voice.settings

import java.security.MessageDigest

/**
 * Proofreading prompts that have shipped as the standard. A saved "custom" prompt that is really one
 * of these is dropped, so the user follows the current standard.
 *
 * [HASHES] is the SHA-256 of each trimmed prompt and, for the longer ones, of its first
 * [se.idealvision.viska.voice.net.Protocol.LEGACY_MAX_PROMPT_CHARS] characters, which is all the app
 * could store up to 0.9.3. The list is the same as in the desktop app
 * (core/proofread/prompts/standard.json); add to both when the standard prompt changes.
 */
object BuiltInPrompts {
    internal val HASHES = setOf(
        "01874858143934e3b5aa8b4b7536f181cf8667cc843f2757cd55c2d8445d9674",
        "01d08435b994b2d2720ab1b81131d520957c88fcf78f5e0d060b822014a6e449",
        "092c9cb03235045d00c2cf411ef7e3f9fbea3ce5fe26143e7d0c46321eea5c1e",
        "09a1cdbe0d5e676e268f99e5037f6026a20e8264280029aab1c158f1fcf4007e",
        "0cda38036e245d3dd022cbb271b3253c7d672ceaea80a3bedca55e22848fa402",
        "0fb8258271b00f3e1be85cdc4cc270fa15e2c5f3f804bf2807ec753708cd4647",
        "156e95713f4807f37df21c67b78f86c1e9a7ef7a1a346d08771129e03f4b0944",
        "1a8f4632972923ce44206280ecafc08fe72e33a6a20589a7ba0bae3a5978b0f2",
        "2d779a9cf722429edce70ea9133ff45d1e488cebfbdb77041572a241a6dd9f4b",
        "2e57e1033e058feac303367db6147b34042dae2aa7a3227cb4be1af1951a5fd8",
        "3e1b2f9906610959d65488ca0c8bffde38a50f9dfe728d9f0f9316c4da421ed8",
        "47d64597454537603f1ff2b3cbe34d123f7e8371a02dfbd071fb0bd1f4b77e88",
        "4acf08486637ff3155221072312e830f5200cafd5ea575b872aedaf9d3bfacf7",
        "51c3db1a69393a7494991e7ca10b2cae94fb8ee107710ec49600210da68f9334",
        "5aac108435543820beaaa5cb797e8a8e05a790b64856e32a03e04e2e7aa79704",
        "5ae00209ed888607df01a17292bb2e273faaf691bf8a0acccbfecb457b9c7992",
        "5c59e3b82bb7eb0b542795fce0749df627384aa441656af7d7abde6e2815e0d5",
        "5f8b06344ca93ed71d74250a780794ec3e288d199a088270a667d52d0befea9b",
        "5fdac6143ee958b56ad05a5c9812706b70255cfe13acff461ec80e9a1e5bf29c",
        "5fe972e3d4f35cd209e63d9e6e220c323ee600d43d2690bb32617fc991bb5ae9",
        "60f893a73d184525b762ad0483424bb17c14d9693b022eac8c2cf3c79fd40fa5",
        "6311d9b93e2dba4b958771e91285aa5f14866518ba162d8e3f0866f7885ff1aa",
        "64e09698040b79009cc02f11c82752d02505aaf8794055d92b3e159dc2110a98",
        "691bc5b9c39896d9822cd5b0166367aeaf0c3e709d0b53d10883665ac062dd68",
        "7f8ea019f47fbb7134f19f1f00809fa64bc5190dc92d77b35171f679d7030013",
        "86937714e2824db108f43e2c7d2e3c72c698bbdbc9adf59e656c2e85cad2bb15",
        "8751c4acc04c55db60563b0ca1d71a6d06cb3caa5b251a63276ee4eb7224e662",
        "965bcaa742f79e88c703f864460b37235d16fbbe0f1732ab49a35ee8ab6bba53",
        "97159bd7244a588ca6164b537c7402c6b4727b723a29197ff4c790a36ffa0d2f",
        "9f538805c25c23d2970abd17e76acd87b4bd30ffe6ae9199907d1607909cb706",
        "a1cbc997638a90d3b4806052418c99028746efcdca2cd6cc5150b28b53088fd7",
        "a2e3310b5ec180352783af93ad0e7a42ca759501b5605a242f14a0dfa6ebe506",
        "b044ff7c00f73ddaead212ebbf573bd0622438471ba5f0e484b50d8e47236554",
        "b104a254f5f159ab76c0aecef6ab6a673d25edb68e92fac5420acb0b95433f60",
        "b21d556cb871546f3f52b4c7088624a472a1103685b337c4cad9be5f1a946497",
        "b256894913bab029cfbaf014cebcfc17dfd808433c51d575486b45a8a8e7300b",
        "b4aba512a4d999cc9607a128eceffaad4ae322793d48620537283cfdebf335f0",
        "c518417f24cb80ed7c3ddee6061276dbdd4f38ba40da13944a439bbeddfaaa41",
        "cde1d651054aa5302786da09a8558f607feb458d507990bcda14534983b0b1fe",
        "ce36e5e876cb1b096b803955b74286f036baf2736cbab8a444c1fda5cc09c6f4",
        "d7ff1f95bb1f97fcbcfff8c8d28205a6a7a60af0ec850700461560109147ec34",
        "dec796b84578716370200da4a8e5b09d017cf5ce2c5b017e791be974b9ca0240",
        "e06f64a62bc47684eef066ad9f992ad3916f27b1101c3b6b5fa9f2b0534dfc91",
        "e0a6a3a48ca06045e20b59beb308635206c7217c150c068c87dcc9888d409dfe",
        "e5160bc0ea5c6e672917d0ca559da2c93618c29fd0a996fc3b8577a4e75b418d",
        "e6e6f7e12c6c8ff918f69215620bcfee2a3507f5a6e4a0639ff052872c24beb2",
        "ed1c1061c79ed012d783e1f69df0df254197900f4a7c3558a6e826e83d6727f7",
        "efc1796362b1d0745f7c73bca04ef7cf64b8ef5d28cb302efbfc9823de6e4306",
        "f2f6b3e01cf87f41bd9c0d3e5fae5dfcfee3e760ba864af6ffcc4301d4c69513",
        "f53b12147026e79b76ba25084238cb824535986660ff199bd94607a436a00f02",
    )

    fun isBuiltIn(prompt: String): Boolean = sha256(prompt.trim()) in HASHES

    private fun sha256(text: String): String = MessageDigest.getInstance("SHA-256")
        .digest(text.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it.toInt() and 255) }
}
