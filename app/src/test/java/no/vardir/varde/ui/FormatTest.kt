package no.vardir.varde.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class FormatTest {
    @Test fun pluralizes() {
        assertEquals("1 check", plural(1, "check"))
        assertEquals("0 checks", plural(0, "check"))
        assertEquals("3 linked repositories", plural(3, "linked repository", "linked repositories"))
        assertEquals("1 linked repository", plural(1, "linked repository", "linked repositories"))
    }
}
