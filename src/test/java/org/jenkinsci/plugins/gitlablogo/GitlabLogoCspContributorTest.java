package org.jenkinsci.plugins.gitlablogo;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import hudson.ExtensionList;
import java.util.Arrays;
import java.util.List;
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
        GitlabLogoProjectCache.PROJECT_CACHE.clear();
    }

    @Test
    void addsConfiguredEndpointOriginAndTracksChanges(JenkinsRule jenkinsRule) throws Exception {
        GitlabLogoProperty.DescriptorImpl descriptor =
                ExtensionList.lookupSingleton(GitlabLogoProperty.DescriptorImpl.class);

        List<String> initialImgSrc = imgSrcTokens();
        assertTrue(initialImgSrc.contains(Directive.SELF));
        assertFalse(initialImgSrc.contains("https://gitlab.example.com"));

        JSONObject formData = new JSONObject();
        formData.put("privateToken", "");
        formData.put("endpointUrl", "  https://gitlab.example.com/gitlab/  ");
        descriptor.configure((StaplerRequest2) null, formData);

        List<String> updatedImgSrc = imgSrcTokens();
        assertTrue(updatedImgSrc.contains("https://gitlab.example.com"));

        formData.put("endpointUrl", "http://gitlab.internal:8443");
        descriptor.configure((StaplerRequest2) null, formData);

        List<String> replacedImgSrc = imgSrcTokens();
        assertTrue(replacedImgSrc.contains("http://gitlab.internal:8443"));
        assertFalse(replacedImgSrc.contains("https://gitlab.example.com"));
    }

    @Test
    void addsCachedProjectAvatarOriginsAndClearsWithCache(JenkinsRule jenkinsRule) {
        Project cdnProject = new Project();
        cdnProject.setAvatarUrl("https://cdn.example.net/uploads/-/system/project/avatar/1/logo.png");
        GitlabLogoProjectCache.PROJECT_CACHE.put("group/cdn-project", cdnProject);

        Project customPortProject = new Project();
        customPortProject.setAvatarUrl("http://assets.internal:8081/avatar.png");
        GitlabLogoProjectCache.PROJECT_CACHE.put("group/port-project", customPortProject);

        Project relativeProject = new Project();
        relativeProject.setAvatarUrl("/uploads/-/system/project/avatar/2/logo.png");
        GitlabLogoProjectCache.PROJECT_CACHE.put("group/relative", relativeProject);

        List<String> imgSrc = imgSrcTokens();
        assertTrue(imgSrc.contains("https://cdn.example.net"));
        assertTrue(imgSrc.contains("http://assets.internal:8081"));

        ExtensionList.lookupSingleton(GitlabLogoProperty.DescriptorImpl.class).doClearCache(null, null);

        List<String> clearedImgSrc = imgSrcTokens();
        assertFalse(clearedImgSrc.contains("https://cdn.example.net"));
        assertFalse(clearedImgSrc.contains("http://assets.internal:8081"));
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
        GitlabLogoProjectCache.PROJECT_CACHE.put("group/bad-scheme", badScheme);

        Project malformed = new Project();
        malformed.setAvatarUrl("not a valid uri");
        GitlabLogoProjectCache.PROJECT_CACHE.put("group/malformed", malformed);

        List<String> imgSrc = imgSrcTokens();
        assertFalse(imgSrc.contains("ftp://gitlab.example.com"));
        assertFalse(imgSrc.stream().anyMatch(token -> token.contains("javascript:")));
    }

    @Test
    void includesConfiguredOriginInEnforcedResponseHeader(JenkinsRule jenkinsRule) throws Exception {
        ExtensionList.lookupSingleton(CspConfiguration.class).setEnforce(true);

        GitlabLogoProperty.DescriptorImpl descriptor =
                ExtensionList.lookupSingleton(GitlabLogoProperty.DescriptorImpl.class);
        JSONObject formData = new JSONObject();
        formData.put("privateToken", "");
        formData.put("endpointUrl", "https://gitlab.example.org");
        descriptor.configure((StaplerRequest2) null, formData);

        Project cachedProject = new Project();
        cachedProject.setAvatarUrl("https://avatars.example.org/uploads/-/system/project/avatar/5/logo.png");
        GitlabLogoProjectCache.PROJECT_CACHE.put("group/repo", cachedProject);

        try (JenkinsRule.WebClient webClient = jenkinsRule.createWebClient()) {
            HtmlPage page = webClient.goTo("");
            String cspHeader = page.getWebResponse().getResponseHeaderValue("Content-Security-Policy");
            assertNotNull(cspHeader);
            assertTrue(cspHeader.contains("https://gitlab.example.org"));
            assertTrue(cspHeader.contains("https://avatars.example.org"));
        }
    }

    private static List<String> imgSrcTokens() {
        String imgSrc = new CspBuilder().withDefaultContributions().buildDirectives().get(Directive.IMG_SRC);
        assertNotNull(imgSrc);
        return Arrays.asList(imgSrc.split("\\s+"));
    }
}
