package com.bondocsystems.chat.config;

import java.net.URI;
import java.util.Locale;
import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Default-deny policy for off-device Ollama endpoints.
 * Remote access is allowed only with explicit operator approval and TLS.
 */
@Component
public class AiProviderEndpointPolicy {
    private static final Set<String> LOCAL_HOSTS =
            Set.of("localhost", "127.0.0.1", "::1", "host.docker.internal");

    public AiProviderEndpointPolicy(
            @Value("${spring.ai.ollama.base-url:http://localhost:11434}") String baseUrl,
            @Value("${fintech.ai.privacy.allow-remote-provider:false}") boolean allowRemote) {
        validate(baseUrl, allowRemote);
    }

    static void validate(String baseUrl, boolean allowRemote) {
        URI endpoint;
        try {
            endpoint = URI.create(baseUrl);
        } catch (RuntimeException exception) {
            throw new IllegalArgumentException("Invalid Ollama provider URL", exception);
        }
        String scheme = endpoint.getScheme();
        String host = endpoint.getHost();
        if (scheme == null || host == null || endpoint.getRawUserInfo() != null
                || endpoint.getRawQuery() != null || endpoint.getRawFragment() != null) {
            throw new IllegalArgumentException("Ollama URL must specify a host without credentials, query or fragment");
        }
        String normalizedHost = host.toLowerCase(Locale.ROOT);
        String normalizedScheme = scheme.toLowerCase(Locale.ROOT);
        boolean local = LOCAL_HOSTS.contains(normalizedHost);
        if (local && (normalizedScheme.equals("http") || normalizedScheme.equals("https"))) return;
        if (!allowRemote) {
            throw new IllegalStateException(
                    "Remote AI inference is disabled to protect financial data. "
                            + "Use local Ollama or explicitly enable remote inference.");
        }
        if (!normalizedScheme.equals("https")) {
            throw new IllegalStateException("Remote AI inference requires an HTTPS endpoint");
        }
    }
}
