package in.pearlsociety.auth;

import org.junit.jupiter.api.Test;
import org.springframework.mail.MailAuthenticationException;
import org.springframework.mail.MailSendException;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class OtpMailerTest {

    @Test
    void send_transientFailureThenSuccess_retriesOnceAndSucceeds() {
        JavaMailSender sender = mock(JavaMailSender.class);
        doThrow(new MailSendException("Temporary SMTP timeout"))
                .doNothing()
                .when(sender).send(any(SimpleMailMessage.class));

        OtpMailer mailer = new OtpMailer(sender, "noreply@pearlsociety.example", 0L);
        assertDoesNotThrow(() -> mailer.send("resident@example.com", "654321", "login"));
        verify(sender, times(2)).send(any(SimpleMailMessage.class));
    }

    @Test
    void send_permanentFailure_throwsOtpDeliveryExceptionWithoutLeakingOtp() {
        JavaMailSender sender = mock(JavaMailSender.class);
        doThrow(new MailSendException("550 Relay denied for secret-otp-654321"))
                .when(sender).send(any(SimpleMailMessage.class));

        OtpMailer mailer = new OtpMailer(sender, "noreply@pearlsociety.example", 0L);
        OtpDeliveryException ex = assertThrows(OtpDeliveryException.class,
                () -> mailer.send("resident@example.com", "654321", "login"));
        assertFalse(ex.getMessage().contains("654321"));
        assertFalse(ex.getMessage().contains("resident@example.com"));
        verify(sender, times(2)).send(any(SimpleMailMessage.class));
    }

    @Test
    void send_authFailure_doesNotRetryAndThrowsOtpDeliveryException() {
        JavaMailSender sender = mock(JavaMailSender.class);
        doThrow(new MailAuthenticationException("535 Bad credentials"))
                .when(sender).send(any(SimpleMailMessage.class));

        OtpMailer mailer = new OtpMailer(sender, "noreply@pearlsociety.example", 0L);
        assertThrows(OtpDeliveryException.class,
                () -> mailer.send("resident@example.com", "112233", "admin_login"));
        verify(sender, times(1)).send(any(SimpleMailMessage.class));
    }

    @Test
    void send_missingFromAddress_throwsIllegalState() {
        JavaMailSender sender = mock(JavaMailSender.class);
        OtpMailer mailer = new OtpMailer(sender, "", 0L);
        assertThrows(IllegalStateException.class,
                () -> mailer.send("resident@example.com", "112233", "login"));
        verifyNoInteractions(sender);
    }
}
