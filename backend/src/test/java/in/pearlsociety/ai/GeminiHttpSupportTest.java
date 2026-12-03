package in.pearlsociety.ai;

import com.fasterxml.jackson.databind.ObjectMapper;
import in.pearlsociety.ai.GeminiHttpSupport.CallResult;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class GeminiHttpSupportTest {

    @SuppressWarnings("unchecked")
    @Test
    void generateJson_sendsApiKeyInHeaderAndRetriesTransient503() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<String> r503 = mock(HttpResponse.class);
        HttpResponse<String> r200 = mock(HttpResponse.class);
        when(r503.statusCode()).thenReturn(503);
        when(r200.statusCode()).thenReturn(200);
        when(r200.body()).thenReturn("""
                {"candidates":[{"content":{"parts":[{"text":"{\\"ok\\":true}"}]}}]}
                """);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(r503, r200);

        GeminiHttpSupport support = new GeminiHttpSupport(
                new ObjectMapper(), client, "test-secret-key", "gemini-1.5-flash",
                "https://generativelanguage.googleapis.com/v1beta", 5, 1, 10, 0L);

        CallResult res = support.generateJson("test_op", Map.of("test", 1));
        assertTrue(res.success());
        assertEquals("{\"ok\":true}", res.text());

        ArgumentCaptor<HttpRequest> reqCap = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client, times(2)).send(reqCap.capture(), any());
        HttpRequest sent = reqCap.getValue();
        assertFalse(sent.uri().toString().contains("test-secret-key"));
        assertEquals("test-secret-key", sent.headers().firstValue("x-goog-api-key").orElse(null));
    }

    @SuppressWarnings("unchecked")
    @Test
    void generateJson_permanent400OrIoTimeout_returnsFailureWithoutThrowing() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<String> r400 = mock(HttpResponse.class);
        when(r400.statusCode()).thenReturn(400);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(r400);

        GeminiHttpSupport support = new GeminiHttpSupport(
                new ObjectMapper(), client, "test-secret-key", "gemini-1.5-flash",
                "https://generativelanguage.googleapis.com/v1beta", 5, 2, 10, 0L);

        CallResult badReq = support.generateJson("test_op", Map.of("test", 1));
        assertFalse(badReq.success());
        assertEquals(400, badReq.statusCode());
        verify(client, times(1)).send(any(), any());

        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("Read timed out"));
        CallResult ioFail = support.generateJson("test_op", Map.of("test", 1));
        assertFalse(ioFail.success());
    }

    @SuppressWarnings("unchecked")
    @Test
    void generateJson_http404_returnsActionableModelUnavailableMessageWithoutRetry() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<String> r404 = mock(HttpResponse.class);
        when(r404.statusCode()).thenReturn(404);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(r404);

        GeminiHttpSupport support = new GeminiHttpSupport(
                new ObjectMapper(), client, "test-secret-key", "gemini-2.5-flash",
                "https://generativelanguage.googleapis.com/v1beta", 5, 2, 10, 0L);

        CallResult res = support.generateJson("test_op", Map.of("test", 1));
        assertFalse(res.success());
        assertEquals(404, res.statusCode());
        assertEquals("AI model unavailable (HTTP 404); verify GEMINI_MODEL configuration and review manually", res.failureReason());
        verify(client, times(1)).send(any(), any());
    }
}
