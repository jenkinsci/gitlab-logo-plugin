package org.jenkinsci.plugins.gitlablogo;

import hudson.Extension;
import hudson.ExtensionList;
import java.util.LinkedHashSet;
import java.util.Set;
import jenkins.model.Jenkins;
import jenkins.security.csp.AvatarContributor;
import jenkins.security.csp.Contributor;
import jenkins.security.csp.CspBuilder;
import jenkins.security.csp.Directive;
import org.gitlab4j.api.models.Project;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.accmod.restrictions.suppressions.SuppressRestrictedWarnings;

/**
 * Contributes configured GitLab endpoint and cached project avatar origins to Jenkins CSP {@code img-src}.
 */
@Extension
@Restricted(NoExternalUse.class)
@SuppressRestrictedWarnings({
    AvatarContributor.class,
    Contributor.class,
    CspBuilder.class,
    Directive.class
})
public class GitlabLogoCspContributor implements Contributor {

    @Override
    public void apply(CspBuilder cspBuilder) {
        Set<String> allowedOrigins = new LinkedHashSet<>();

        if (Jenkins.getInstanceOrNull() != null) {
            for (GitlabLogoProperty.DescriptorImpl descriptor :
                    ExtensionList.lookup(GitlabLogoProperty.DescriptorImpl.class)) {
                addOrigin(allowedOrigins, descriptor.getEndpointUrl());
            }
        }

        for (Project project : GitlabLogoProjectCache.PROJECT_CACHE.values()) {
            if (project != null) {
                addOrigin(allowedOrigins, project.getAvatarUrl());
            }
        }

        if (!allowedOrigins.isEmpty()) {
            cspBuilder.add(Directive.IMG_SRC, allowedOrigins.toArray(String[]::new));
        }
    }

    private static void addOrigin(Set<String> origins, String url) {
        if (url == null) {
            return;
        }
        String trimmed = url.trim();
        if (trimmed.isEmpty()) {
            return;
        }
        String origin = AvatarContributor.extractDomainFromUrl(trimmed);
        if (origin != null) {
            origins.add(origin);
        }
    }
}
