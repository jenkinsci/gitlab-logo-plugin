package org.jenkinsci.plugins.gitlablogo;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import hudson.Extension;
import hudson.ExtensionList;
import java.util.Set;
import jenkins.model.Jenkins;
import jenkins.security.csp.AvatarContributor;
import jenkins.security.csp.Contributor;
import jenkins.security.csp.CspBuilder;
import jenkins.security.csp.Directive;
import org.kohsuke.accmod.Restricted;
import org.kohsuke.accmod.restrictions.NoExternalUse;
import org.kohsuke.accmod.restrictions.suppressions.SuppressRestrictedWarnings;

/**
 * Contributes configured GitLab endpoint and cached project avatar origins to Jenkins CSP {@code img-src}.
 *
 * <p>Because Jenkins constructs the {@code Content-Security-Policy} header before {@code column.jelly} runs,
 * external avatar origins that differ from the configured GitLab endpoint are only allowlisted on subsequent
 * requests after the project cache is populated.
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
        if (Jenkins.getInstanceOrNull() != null) {
            for (GitlabLogoProperty.DescriptorImpl descriptor :
                    ExtensionList.lookup(GitlabLogoProperty.DescriptorImpl.class)) {
                String endpointOrigin = descriptor.getEndpointOrigin();
                if (endpointOrigin != null) {
                    cspBuilder.add(Directive.IMG_SRC, endpointOrigin);
                }
            }
        }

        Set<String> avatarOrigins = GitlabLogoProjectCache.getAvatarOrigins();
        if (!avatarOrigins.isEmpty()) {
            cspBuilder.add(Directive.IMG_SRC, avatarOrigins.toArray(String[]::new));
        }
    }

    @CheckForNull
    static String extractOrigin(@CheckForNull String url) {
        if (url == null) {
            return null;
        }
        String trimmed = url.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        return AvatarContributor.extractDomainFromUrl(trimmed);
    }
}
