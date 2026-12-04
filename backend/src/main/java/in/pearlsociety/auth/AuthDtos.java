package in.pearlsociety.auth;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public final class AuthDtos {
    private AuthDtos() {}

    public record SignupRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Size(min = 2, max = 255) String full_name,
            @Size(max = 32) String phone) {}

    public record ResidentSignupRequest(
            @NotBlank @Size(min = 2, max = 255) String full_name,
            @NotBlank @Email @Size(max = 255) String email,
            @Size(max = 32) String phone,
            @NotNull Long society_id,
            Long building_id,
            Long flat_id,
            @Size(max = 40) String flat_unit_number,
            @Size(min = 8, max = 255) String password) {
        public ResidentSignupRequest(String full_name, String email, String phone,
                                     Long society_id, Long building_id, Long flat_id) {
            this(full_name, email, phone, society_id, building_id, flat_id, null, null);
        }

        public ResidentSignupRequest(String full_name, String email, String phone,
                                     Long society_id, Long building_id, Long flat_id,
                                     String flat_unit_number) {
            this(full_name, email, phone, society_id, building_id, flat_id, flat_unit_number, null);
        }
    }

    public record OtpRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Pattern(regexp = "signup_verification|login|admin_login") String purpose) {}

    public record VerifyOtpRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Pattern(regexp = "\\d{6}") String otp,
            @NotBlank @Pattern(regexp = "signup_verification|login|admin_login") String purpose,
            Long society_id) {
        public VerifyOtpRequest(String email, String otp, String purpose) {
            this(email, otp, purpose, null);
        }
    }

    public record AdminLoginRequest(
            @NotNull Long society_id,
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Size(min = 1, max = 255) String password) {}

    public record AdminChangePasswordRequest(
            @NotNull Long society_id,
            @NotBlank @Size(min = 1, max = 255) String current_password,
            @NotBlank @Size(min = 12, max = 255) String new_password) {}

    public record AdminForgotPasswordRequest(
            @NotNull Long society_id,
            @NotBlank @Email @Size(max = 255) String email) {}

    public record AdminResetPasswordRequest(
            @NotNull Long society_id,
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Pattern(regexp = "\\d{6}") String otp,
            @NotBlank @Size(min = 12, max = 255) String new_password) {}

    public record ResidentLoginRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Size(min = 1, max = 255) String password) {}

    public record ResidentSetPasswordRequest(
            @Size(max = 255) String current_password,
            @NotBlank @Size(min = 8, max = 255) String new_password) {}

    public record ResidentForgotPasswordRequest(
            @NotBlank @Email @Size(max = 255) String email) {}

    public record ResidentResetPasswordRequest(
            @NotBlank @Email @Size(max = 255) String email,
            @NotBlank @Pattern(regexp = "\\d{6}") String otp,
            @NotBlank @Size(min = 8, max = 255) String new_password) {}
}
