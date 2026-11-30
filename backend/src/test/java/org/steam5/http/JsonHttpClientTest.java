package org.steam5.http;

import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class JsonHttpClientTest {

    private final SteamHttpClient httpClient = mock(SteamHttpClient.class);
    private final JsonHttpClient jsonHttpClient = new JsonHttpClient(httpClient, new ObjectMapper());

    @Test
    void rejectsHtmlWithAClearMessageAndWithoutLeakingTheKey() throws Exception {
        when(httpClient.get("https://example.test/api?key=secret"))
                .thenReturn("  <!DOCTYPE html><html></html>");

        final IOException thrown = assertThrows(IOException.class,
                () -> jsonHttpClient.getJson("https://example.test/api?key=secret"));

        assertTrue(thrown.getMessage().contains("HTML instead of JSON"), thrown.getMessage());
        assertTrue(thrown.getMessage().contains("key=***"), thrown.getMessage());
    }
}
