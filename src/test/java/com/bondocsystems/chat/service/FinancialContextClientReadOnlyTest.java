package com.bondocsystems.chat.service;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpMethod;

/** AI-009: LLM input must not turn the read-only financial connector into a writer. */
class FinancialContextClientReadOnlyTest {
    private static final URI CONTEXT = URI.create(
            "http://transaction-service:8087/transactions/ai-context?days=90&limit=250");

    @Test
    void permitsOnlyTheApprovedReadOfAuthenticatedFinancialContext() {
        assertThatCode(() -> FinancialContextClient.requireReadOnlyFinancialContext(
                HttpMethod.GET, CONTEXT)).doesNotThrowAnyException();
    }

    @Test
    void deniesAllFinancialMutationVerbsEvenOnTheReadEndpoint() {
        for (HttpMethod method : new HttpMethod[] {
                HttpMethod.POST, HttpMethod.PUT, HttpMethod.PATCH,
                HttpMethod.DELETE, HttpMethod.HEAD, HttpMethod.OPTIONS }) {
            assertThatThrownBy(() -> FinancialContextClient.requireReadOnlyFinancialContext(method, CONTEXT))
                    .isInstanceOf(SecurityException.class);
        }
    }

    @Test
    void deniesAccessToFinancialWriteAndNonAllowlistedReadEndpoints() {
        for (String path : new String[] {
                "/transactions",
                "/transactions/import/plaid",
                "/accounts",
                "/payments",
                "/transactions/ai-context/../import/plaid",
                "/transactions/ai-context/extra" }) {
            assertThatThrownBy(() -> FinancialContextClient.requireReadOnlyFinancialContext(
                    HttpMethod.GET, URI.create("http://transaction-service:8087" + path)))
                    .isInstanceOf(SecurityException.class);
        }
    }

    @Test
    void rejectsMissingTargetAndUrlEmbeddedCredentials() {
        assertThatThrownBy(() -> FinancialContextClient.requireReadOnlyFinancialContext(HttpMethod.GET, null))
                .isInstanceOf(SecurityException.class);
        assertThatThrownBy(() -> FinancialContextClient.requireReadOnlyFinancialContext(
                HttpMethod.GET, URI.create("http://user:pass@transaction-service:8087/transactions/ai-context")))
                .isInstanceOf(SecurityException.class);
    }
}
