package org.jenkinsci.plugins.gitlablogo;

import edu.umd.cs.findbugs.annotations.CheckForNull;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Function;
import org.gitlab4j.api.models.Project;

class GitlabLogoProjectCache {

  private static final class CacheState {
    final ConcurrentMap<String, Project> projects = new ConcurrentHashMap<>();
    final Set<String> avatarOrigins = ConcurrentHashMap.newKeySet();
    final Set<String> unmodifiableAvatarOrigins = Collections.unmodifiableSet(avatarOrigins);
  }

  private static volatile CacheState state = new CacheState();

  @CheckForNull
  static Project getOrLoad(@CheckForNull String repositoryName, Function<String, Project> loader) {
    if (repositoryName == null) {
      return null;
    }
    CacheState current = state;
    Project cached = current.projects.get(repositoryName);
    if (cached != null) {
      return cached;
    }
    Project loaded = current.projects.computeIfAbsent(repositoryName, loader);
    if (loaded != null) {
      String origin = GitlabLogoCspContributor.extractOrigin(loaded.getAvatarUrl());
      if (origin != null) {
        synchronized (current) {
          if (current.projects.get(repositoryName) == loaded) {
            current.avatarOrigins.add(origin);
          }
        }
      }
    }
    return loaded;
  }

  static void put(@CheckForNull String repositoryName, @CheckForNull Project project) {
    if (repositoryName == null) {
      return;
    }
    CacheState current = state;
    synchronized (current) {
      if (project == null) {
        if (current.projects.remove(repositoryName) != null) {
          rebuildOrigins(current);
        }
        return;
      }
      Project previous = current.projects.put(repositoryName, project);
      if (previous == null) {
        addAvatarOrigin(current.avatarOrigins, project.getAvatarUrl());
      } else {
        rebuildOrigins(current);
      }
    }
  }

  static void clear() {
    state = new CacheState();
  }

  static Set<String> getAvatarOrigins() {
    return state.unmodifiableAvatarOrigins;
  }

  private static void rebuildOrigins(CacheState current) {
    Set<String> rebuilt = new HashSet<>();
    for (Project cached : current.projects.values()) {
      if (cached != null) {
        addAvatarOrigin(rebuilt, cached.getAvatarUrl());
      }
    }
    current.avatarOrigins.retainAll(rebuilt);
    current.avatarOrigins.addAll(rebuilt);
  }

  private static void addAvatarOrigin(Set<String> origins, @CheckForNull String avatarUrl) {
    String origin = GitlabLogoCspContributor.extractOrigin(avatarUrl);
    if (origin != null) {
      origins.add(origin);
    }
  }
}
