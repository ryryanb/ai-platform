package com.bondocsystems.chat.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class AiProviderEndpointPolicyTest {
    @Test
    void permitsLocalOllamaWithoutRemoteOptIn() {
        assertThatCode(() -> AiProviderEndpointPolicy.validate("http://localhost:11434", false))
                .doesNotThrowAnyException();
        assertThatCode(() -> AiProviderEndpointPolicy.validate("http://host.docker.internal:11434", false))
                .doesNotThrowAnyException();
        assertThatCode(() -> AiProviderEndpointPolicy.validate("http://127.0.0.1:11434", false))
                .doesNotThrowAnyException();
    }

    @Test
    void blocksRemoteProviderByDefaultEvenOverHttps() {
        assertThatThrownBy(() -> AiProviderEndpointPolicy.validate("https://inference.example.com", false))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("Remote AI inference is disabled");
    }

    @Test
    void remoteProviderRequiresTlsAndExplicitOptIn() {
        assertThatThrownBy(() -> AiProviderEndpointPolicy.validate("http://inference.example.com", true))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("HTTPS");
        assertThatCode(() -> AiProviderEndpointPolicy.validate("https://inference.example.com", true))
                .doesNotThrowAnyException();
    }

    @Test
    void refusesProviderUrlsEmbeddingCredentials() {
        assertThatThrownBy(() -> AiProviderEndpointPolicy.validate(
                "https://name:secret@inference.example.com", true))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
