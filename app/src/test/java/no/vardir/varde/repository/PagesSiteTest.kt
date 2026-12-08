package no.vardir.varde.repository

import org.junit.Assert.*
import org.junit.Test

class PagesSiteTest {
    @Test fun recognizesPagesDeployWorkflows() {
        assertTrue(deploysPages("jobs:\n  deploy:\n    steps:\n      - uses: actions/deploy-pages@v4\n"))
        assertTrue(deploysPages("      - uses: peaceiris/actions-gh-pages@v4"))
        assertTrue(deploysPages("      - uses: JamesIves/github-pages-deploy-action@v4"))
        assertTrue(deploysPages("      - run: mkdocs gh-deploy --force"))
        assertTrue(deploysPages("    environment:\n      name: github-pages\n      url: \${{ steps.deployment.outputs.page_url }}"))
        assertTrue(deploysPages("    environment: 'github-pages'"))
    }

    @Test fun ignoresOtherWorkflowsAndComments() {
        assertFalse(deploysPages("steps:\n  - uses: actions/checkout@v4\n  - run: gradle build"))
        assertFalse(deploysPages("# - uses: actions/deploy-pages@v4\n  - run: make # was peaceiris/actions-gh-pages"))
        assertFalse(deploysPages("    environment: production"))
    }

    @Test fun defaultAddressFollowsGitHubsRules() {
        assertEquals("https://acme.github.io/docs/", defaultPagesUrl("Acme", "docs"))
        assertEquals("https://acme.github.io/", defaultPagesUrl("Acme", "acme.github.io"))
    }

    @Test fun pagesApiAddressIsKeptOnlyWhenItIsAWebAddress() {
        assertEquals("https://docs.example.com/", parsePagesUrl("""{"html_url":"https://docs.example.com/","build_type":"workflow"}"""))
        assertNull(parsePagesUrl("""{"html_url":"javascript:alert(1)"}"""))
        assertNull(parsePagesUrl("not json"))
        assertEquals("docs.example.com/guide", PagesSite("https://docs.example.com/guide/", null, true).label)
    }

    @Test fun decodesWorkflowFilesFromTheContentsApi() {
        val encoded = java.util.Base64.getMimeEncoder().encodeToString("uses: actions/deploy-pages@v4".toByteArray())
        val text = contentText("""{"content":"${encoded.replace("\r\n", "\\n")}"}""") { java.util.Base64.getMimeDecoder().decode(it) }
        assertEquals("uses: actions/deploy-pages@v4", text)
        assertNull(contentText("{}") { error("bad") })
    }

    @Test fun runInfoCarriesWhatThePagesButtonNeeds() {
        val run = parseRunInfo("""{"id":5,"run_number":1,"workflow_id":2,"name":"Pages","status":"completed","conclusion":"success",
            "path":".github/workflows/pages.yml","head_sha":"abc","html_url":"https://github.com/o/r/actions/runs/5"}""")!!
        assertEquals(Triple("success", ".github/workflows/pages.yml", "abc"), Triple(run.conclusion, run.path, run.headSha))
    }
}
