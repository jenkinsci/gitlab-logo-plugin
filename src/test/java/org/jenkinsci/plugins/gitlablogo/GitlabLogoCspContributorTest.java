package org.jenkinsci.plugins.gitlablogo;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.sun.net.httpserver.HttpServer;
import hudson.ExtensionList;
import hudson.model.FreeStyleProject;
import hudson.model.ListView;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;
import jenkins.security.csp.Contributor;
import jenkins.security.csp.CspBuilder;
import jenkins.security.csp.Directive;
import jenkins.security.csp.impl.CspConfiguration;
import net.sf.json.JSONObject;
import org.gitlab4j.api.models.Project;
import org.htmlunit.html.HtmlPage;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.jvnet.hudson.test.JenkinsRule;
import org.jvnet.hudson.test.junit.jupiter.WithJenkins;
import org.kohsuke.accmod.restrictions.suppressions.SuppressRestrictedWarnings;
import org.kohsuke.stapler.StaplerRequest2;

@WithJenkins
@SuppressRestrictedWarnings({
    Contributor.class,
    CspBuilder.class,
    CspConfiguration.class,
    Directive.class
})
class GitlabLogoCspContributorTest {

    @BeforeEach
    @AfterEach
    void clearProjectCache() {
        GitlabLogoProjectCache.clear();
    }

    @Test
    void addsConfiguredEndpointOriginAndInvalidatesCacheOnEndpointChange(JenkinsRule jenkinsRule) throws Exception {
        GitlabLogoProperty.DescriptorImpl descriptor =
                ExtensionList.lookupSingleton(GitlabLogoProperty.DescriptorImpl.class);

        List<String> initialImgSrc = imgSrcTokens();
        assertTrue(initialImgSrc.contains(Directive.SELF));
        assertFalse(initialImgSrc.contains("https://gitlab.example.com"));

        JSONObject formData = new JSONObject();
        formData.put("privateToken", "token-1");
        formData.put("endpointUrl", "  https://gitlab.example.com/gitlab/  ");
        descriptor.configure((StaplerRequest2) null, formData);

        Project oldProject = new Project();
        oldProject.setAvatarUrl("https://old-cdn.example.net/uploads/avatar.png");
        GitlabLogoProjectCache.put("group/old-project", oldProject);

        List<String> updatedImgSrc = imgSrcTokens();
        assertTrue(updatedImgSrc.contains("https://gitlab.example.com"));
        assertTrue(updatedImgSrc.contains("https://old-cdn.example.net"));

        // Updating only the token while keeping endpointUrl unchanged preserves cached avatar origins.
        formData.put("privateToken", "token-2");
        descriptor.configure((StaplerRequest2) null, formData);
        assertTrue(imgSrcTokens().contains("https://old-cdn.example.net"));

        // Changing endpointUrl invalidates cached project avatars from the previous GitLab instance.
        formData.put("endpointUrl", "http://gitlab.internal:8443");
        descriptor.configure((StaplerRequest2) null, formData);

        List<String> replacedImgSrc = imgSrcTokens();
        assertTrue(replacedImgSrc.contains("http://gitlab.internal:8443"));
        assertFalse(replacedImgSrc.contains("https://gitlab.example.com"));
        assertFalse(replacedImgSrc.contains("https://old-cdn.example.net"));
        assertTrue(GitlabLogoProjectCache.getAvatarOrigins().isEmpty());

        // Reloading unchanged configuration from disk preserves cached avatar origins.
        Project currentProject = new Project();
        currentProject.setAvatarUrl("https://current-cdn.example.net/uploads/avatar.png");
        GitlabLogoProjectCache.put("group/current-project", currentProject);

        descriptor.load();
        assertTrue(imgSrcTokens().contains("http://gitlab.internal:8443"));
        assertTrue(imgSrcTokens().contains("https://current-cdn.example.net"));

        // Changing endpointUrl on disk and reloading descriptor configuration invalidates cached project avatars.
        Path configFile = jenkinsRule.jenkins.getRootDir().toPath().resolve(descriptor.getId() + ".xml");
        String updatedXml = Files.readString(configFile, StandardCharsets.UTF_8)
                .replace("http://gitlab.internal:8443", "https://gitlab-reloaded.example.org");
        Files.writeString(configFile, updatedXml, StandardCharsets.UTF_8);

        descriptor.load();

        List<String> reloadedImgSrc = imgSrcTokens();
        assertTrue(reloadedImgSrc.contains("https://gitlab-reloaded.example.org"));
        assertFalse(reloadedImgSrc.contains("http://gitlab.internal:8443"));
        assertFalse(reloadedImgSrc.contains("https://current-cdn.example.net"));
        assertTrue(GitlabLogoProjectCache.getAvatarOrigins().isEmpty());
    }

    @Test
    void addsDeduplicatedCachedProjectAvatarOriginsAndClearsWithCache(JenkinsRule jenkinsRule) {
        Project cdnProject1 = new Project();
        cdnProject1.setAvatarUrl("https://cdn.example.net/uploads/-/system/project/avatar/1/logo.png");
        GitlabLogoProjectCache.put("group/cdn-project-1", cdnProject1);

        Project cdnProject2 = new Project();
        cdnProject2.setAvatarUrl("HTTPS://CDN.EXAMPLE.NET/uploads/-/system/project/avatar/2/logo.png");
        GitlabLogoProjectCache.put("group/cdn-project-2", cdnProject2);

        Project customPortProject = new Project();
        customPortProject.setAvatarUrl("http://assets.internal:8081/avatar.png");
        GitlabLogoProjectCache.put("group/port-project", customPortProject);

        Project relativeProject = new Project();
        relativeProject.setAvatarUrl("/uploads/-/system/project/avatar/3/logo.png");
        GitlabLogoProjectCache.put("group/relative", relativeProject);

        assertEquals(
                Set.of("https://cdn.example.net", "http://assets.internal:8081"),
                GitlabLogoProjectCache.getAvatarOrigins());

        List<String> imgSrc = imgSrcTokens();
        assertTrue(imgSrc.contains("https://cdn.example.net"));
        assertTrue(imgSrc.contains("http://assets.internal:8081"));

        // Replacing an entry updates the deduplicated origin set to drop unused origins.
        Project updatedPortProject = new Project();
        updatedPortProject.setAvatarUrl("https://cdn2.example.org/avatar.png");
        GitlabLogoProjectCache.put("group/port-project", updatedPortProject);

        assertEquals(
                Set.of("https://cdn.example.net", "https://cdn2.example.org"),
                GitlabLogoProjectCache.getAvatarOrigins());
        assertFalse(imgSrcTokens().contains("http://assets.internal:8081"));

        // Removing one project while another shares the same origin preserves the origin.
        GitlabLogoProjectCache.put("group/cdn-project-1", null);
        assertEquals(
                Set.of("https://cdn.example.net", "https://cdn2.example.org"),
                GitlabLogoProjectCache.getAvatarOrigins());

        // Removing the last project with that origin drops it from the deduplicated set.
        GitlabLogoProjectCache.put("group/cdn-project-2", null);
        assertEquals(Set.of("https://cdn2.example.org"), GitlabLogoProjectCache.getAvatarOrigins());
        assertFalse(imgSrcTokens().contains("https://cdn.example.net"));

        ExtensionList.lookupSingleton(GitlabLogoProperty.DescriptorImpl.class).doClearCache(null, null);

        List<String> clearedImgSrc = imgSrcTokens();
        assertTrue(GitlabLogoProjectCache.getAvatarOrigins().isEmpty());
        assertFalse(clearedImgSrc.contains("https://cdn.example.net"));
        assertFalse(clearedImgSrc.contains("https://cdn2.example.org"));
    }

    @Test
    void ignoresMalformedAndUnsupportedUrls(JenkinsRule jenkinsRule) throws Exception {
        GitlabLogoProperty.DescriptorImpl descriptor =
                ExtensionList.lookupSingleton(GitlabLogoProperty.DescriptorImpl.class);

        JSONObject formData = new JSONObject();
        formData.put("privateToken", "");
        formData.put("endpointUrl", "ftp://gitlab.example.com/root");
        descriptor.configure((StaplerRequest2) null, formData);

        Project badScheme = new Project();
        badScheme.setAvatarUrl("javascript:alert(1)");
        GitlabLogoProjectCache.put("group/bad-scheme", badScheme);

        Project malformed = new Project();
        malformed.setAvatarUrl("not a valid uri");
        GitlabLogoProjectCache.put("group/malformed", malformed);

        Project blankAvatar = new Project();
        blankAvatar.setAvatarUrl("   ");
        GitlabLogoProjectCache.put("group/blank", blankAvatar);

        List<String> imgSrc = imgSrcTokens();
        assertFalse(imgSrc.contains("ftp://gitlab.example.com"));
        assertFalse(imgSrc.stream().anyMatch(token -> token.contains("javascript:")));
        assertTrue(GitlabLogoProjectCache.getAvatarOrigins().isEmpty());
    }

    @Test
    void staleInFlightLookupDoesNotRepopulateOriginsAfterClear(JenkinsRule jenkinsRule) {
        GitlabLogoProjectCache.getOrLoad("group/in-flight", key -> {
            GitlabLogoProjectCache.clear();
            Project stale = new Project();
            stale.setAvatarUrl("https://stale-gitlab.example.com/avatar.png");
            return stale;
        });

        assertTrue(GitlabLogoProjectCache.getAvatarOrigins().isEmpty());
        assertFalse(imgSrcTokens().contains("https://stale-gitlab.example.com"));
    }

    @Test
    void coldCachePopulatesExternalOriginDuringColumnRenderForSubsequentRequests(JenkinsRule jenkinsRule)
            throws Exception {
        ExtensionList.lookupSingleton(CspConfiguration.class).setEnforce(true);

        HttpServer server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        int port = server.getAddress().getPort();
        String endpointUrl = "http://127.0.0.1:" + port;
        AtomicInteger apiCalls = new AtomicInteger();
        server.createContext("/api/v4/projects/", exchange -> {
            apiCalls.incrementAndGet();
            String body = "{\"id\":5,\"path_with_namespace\":\"group/repo\","
                    + "\"web_url\":\"" + endpointUrl + "/group/repo\","
                    + "\"avatar_url\":\"https://avatars.example.org/uploads/-/system/project/avatar/5/logo.png\"}";
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();

        try {
            GitlabLogoProperty.DescriptorImpl descriptor =
                    ExtensionList.lookupSingleton(GitlabLogoProperty.DescriptorImpl.class);
            JSONObject formData = new JSONObject();
            formData.put("privateToken", "test-token");
            formData.put("endpointUrl", endpointUrl);
            descriptor.configure((StaplerRequest2) null, formData);

            FreeStyleProject job = jenkinsRule.createFreeStyleProject("gitlab-job");
            job.addProperty(new GitlabLogoProperty("group/repo"));

            ListView view = new ListView("gitlab-view", jenkinsRule.jenkins);
            view.add(job);
            view.getColumns().add(new GitlabLogoColumn());
            jenkinsRule.jenkins.addView(view);

            try (JenkinsRule.WebClient webClient = jenkinsRule.createWebClient()) {
                // First render with empty cache: CSP header is built before column.jelly populates the cache.
                HtmlPage firstPage = webClient.goTo(view.getUrl());
                String firstCsp = firstPage.getWebResponse().getResponseHeaderValue("Content-Security-Policy");
                assertNotNull(firstCsp);
                assertTrue(firstCsp.contains(endpointUrl));
                assertFalse(firstCsp.contains("https://avatars.example.org"));
                assertTrue(firstPage
                        .getWebResponse()
                        .getContentAsString()
                        .contains("https://avatars.example.org/uploads/-/system/project/avatar/5/logo.png"));

                // Subsequent render includes the cached external avatar host in CSP img-src.
                HtmlPage refreshedPage = webClient.goTo(view.getUrl());
                String refreshedCsp = refreshedPage.getWebResponse().getResponseHeaderValue("Content-Security-Policy");
                assertNotNull(refreshedCsp);
                assertTrue(refreshedCsp.contains(endpointUrl));
                assertTrue(refreshedCsp.contains("https://avatars.example.org"));
                assertEquals(1, apiCalls.get());

                // Changing the configured endpoint invalidates cached origins from the previous instance.
                formData.put("endpointUrl", "https://gitlab-next.example.org");
                descriptor.configure((StaplerRequest2) null, formData);

                HtmlPage afterEndpointChange = webClient.goTo("");
                String afterChangeCsp =
                        afterEndpointChange.getWebResponse().getResponseHeaderValue("Content-Security-Policy");
                assertNotNull(afterChangeCsp);
                assertTrue(afterChangeCsp.contains("https://gitlab-next.example.org"));
                assertFalse(afterChangeCsp.contains(endpointUrl));
                assertFalse(afterChangeCsp.contains("https://avatars.example.org"));
            }
        } finally {
            server.stop(0);
        }
    }

    private static List<String> imgSrcTokens() {
        String imgSrc = new CspBuilder().withDefaultContributions().buildDirectives().get(Directive.IMG_SRC);
        assertNotNull(imgSrc);
        return Arrays.asList(imgSrc.split("\\s+"));
    }
}
