package no.vardir.varde.ui

/** "1 check", "2 checks". [many] covers words whose plural isn't just an added s. */
internal fun plural(n: Int, word: String, many: String = word + "s"): String = "$n " + if (n == 1) word else many
