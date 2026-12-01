package in.pearlsociety.auth;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.io.IOException;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class BrevoEmailSenderTest {

    @SuppressWarnings("unchecked")
    @Test
    void send_validRequestAndTransientRetry_succeedsWithApiKeyHeader() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<String> r503 = mock(HttpResponse.class);
        HttpResponse<String> r201 = mock(HttpResponse.class);
        when(r503.statusCode()).thenReturn(503);
        when(r201.statusCode()).thenReturn(201);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenReturn(r503, r201);

        BrevoEmailSender sender = new BrevoEmailSender(
                new ObjectMapper(), client, "brevo-test-key", "noreply@pearlsociety.example",
                "Pearl Society", "https://api.brevo.com/v3/smtp/email", 5, 0L);

        assertDoesNotThrow(() -> sender.send("resident@example.com", "654321", "login"));

        ArgumentCaptor<HttpRequest> cap = ArgumentCaptor.forClass(HttpRequest.class);
        verify(client, times(2)).send(cap.capture(), any());
        assertEquals("brevo-test-key", cap.getValue().headers().firstValue("api-key").orElse(null));
    }

    @SuppressWarnings("unchecked")
    @Test
    void send_401Unauthorized_doesNotRetryAndDoesNotLeakKeyOrOtp() throws Exception {
        HttpClient client = mock(HttpClient.class);
        HttpResponse<String> r401 = mock(HttpResponse.class);
        when(r401.statusCode()).thenReturn(401);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class))).thenReturn(r401);

        BrevoEmailSender sender = new BrevoEmailSender(
                new ObjectMapper(), client, "brevo-secret-key", "noreply@pearlsociety.example",
                "Pearl Society", "https://api.brevo.com/v3/smtp/email", 5, 0L);

        OtpDeliveryException ex = assertThrows(OtpDeliveryException.class,
                () -> sender.send("resident@example.com", "998877", "signup_verification"));
        assertFalse(ex.getMessage().contains("brevo-secret-key"));
        assertFalse(ex.getMessage().contains("998877"));
        verify(client, times(1)).send(any(), any());
    }

    @SuppressWarnings("unchecked")
    @Test
    void send_ioTimeoutAfterRetry_throwsOtpDeliveryException() throws Exception {
        HttpClient client = mock(HttpClient.class);
        when(client.send(any(HttpRequest.class), any(HttpResponse.BodyHandler.class)))
                .thenThrow(new IOException("Timed out"));

        BrevoEmailSender sender = new BrevoEmailSender(
                new ObjectMapper(), client, "brevo-key", "noreply@pearlsociety.example",
                "Pearl Society", "https://api.brevo.com/v3/smtp/email", 5, 0L);

        assertThrows(OtpDeliveryException.class,
                () -> sender.send("resident@example.com", "112233", "admin_login"));
        verify(client, times(2)).send(any(), any());
    }

    @Test
    void send_missingConfig_throwsIllegalState() {
        HttpClient client = mock(HttpClient.class);
        BrevoEmailSender sender = new BrevoEmailSender(
                new ObjectMapper(), client, "", "", "Pearl Society", null, 5, 0L);
        assertThrows(IllegalStateException.class,
                () -> sender.send("resident@example.com", "112233", "login"));
        verifyNoInteractions(client);
    }
}
