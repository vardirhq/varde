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

    @Test fun aSiteThatWasNeverPublishedIsNotShown() {
        assertEquals("built", parsePagesStatus("""{"html_url":"https://acme.github.io/docs/","status":"built"}"""))
        assertNull(parsePagesStatus("""{"html_url":"https://acme.github.io/docs/","status":null}"""))
        assertNull(parsePagesStatus("not json"))
        assertTrue(pagesPublished("built", null))
        assertTrue(pagesPublished(null, PagesDeploy("abc", "2026-12-08T10:00:00Z", "", 0)))
        assertFalse(pagesPublished(null, null))
        assertFalse(pagesPublished("errored", null))
    }

    @Test fun siteDetailsSayWhereTheSiteComesFromAndHowFreshItIs() {
        val now = java.time.Instant.parse("2026-12-08T13:00:00Z")
        assertEquals(listOf("GitHub Pages"), siteDetailLines(PagesSite("https://a.github.io/b/", null, true), "main", now))
        assertEquals(listOf("Published by “Docs” · Pages may not be turned on yet"),
            siteDetailLines(PagesSite("https://a.github.io/b/", "Docs", false), "main", now))
        val deploy = PagesDeploy("abc1234def", "2026-12-08T10:00:00Z", "Fix the menu", 0)
        val lines = siteDetailLines(PagesSite("https://a.github.io/b/", null, true, deploy), "main", now)
        assertEquals("GitHub Pages", lines.first())
        assertTrue(lines.contains("Up to date with main"))
    }

    @Test fun freshnessComesFromHowFarBehindTheLiveDeployIs() {
        val site = PagesSite("https://a.github.io/b/", null, true)
        fun behind(n: Int?) = site.copy(deploy = PagesDeploy("abc", "2026-12-08T10:00:00Z", "", n))
        assertEquals(SiteFreshness.Unknown, siteFreshness(site))
        assertEquals(SiteFreshness.Unknown, siteFreshness(behind(null)))
        assertEquals(SiteFreshness.Fresh, siteFreshness(behind(0)))
        assertEquals(SiteFreshness.Stale, siteFreshness(behind(3)))
        assertTrue(siteInfoLabel(SiteFreshness.Stale).contains("aren't live"))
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

    @Test fun findsTheLiveDeploy() {
        val deployments = parsePagesDeployments("""[{"id":9,"sha":"abc1234def","environment":"github-pages"},{"id":0,"sha":"x"},{"id":8,"sha":""}]""")
        assertEquals(listOf(9L to "abc1234def"), deployments)
        assertEquals(emptyList<Pair<Long, String>>(), parsePagesDeployments("{}"))
        assertEquals("2026-12-08T10:00:00Z", liveSince("""[{"state":"success","created_at":"2026-12-08T10:00:00Z"},{"state":"in_progress"}]"""))
        assertNull(liveSince("""[{"state":"inactive","created_at":"2026-12-08T10:00:00Z"}]"""))
        assertNull(liveSince("[]"))
        assertEquals("Fix the menu", commitTitle("""{"sha":"abc","commit":{"message":"Fix the menu\n\nLonger text"}}"""))
        assertEquals("", commitTitle("nope"))
    }

    @Test fun describesHowFreshTheSiteIs() {
        val now = java.time.Instant.parse("2026-12-08T13:00:00Z")
        val deploy = PagesDeploy("abc1234def", "2026-12-08T10:00:00Z", "Fix the menu", 0)
        assertEquals(listOf("Updated 3h ago from abc1234", "“Fix the menu”", "Up to date with main"), deployLines(deploy, "main", now))
        assertEquals("1 newer commit on main isn't live yet", deployLines(deploy.copy(behind = 1), "main", now).last())
        assertEquals("4 newer commits on main aren't live yet", deployLines(deploy.copy(behind = 4), "main", now).last())
        assertEquals(listOf("from abc1234"), deployLines(PagesDeploy("abc1234def", "", "", null), "main", now))
    }
}
