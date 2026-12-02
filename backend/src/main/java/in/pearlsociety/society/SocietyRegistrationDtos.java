package in.pearlsociety.society;

import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.util.List;

public final class SocietyRegistrationDtos {
    private SocietyRegistrationDtos() {}

    public record CreateInvitationRequest(
            @Size(max = 255) String society_name_hint,
            @Min(1) @Max(168) Integer expires_in_hours) {}

    public record FlatSeed(
            @NotBlank @Size(max = 40) String unit_number,
            @NotNull @DecimalMin(value = "0.00") BigDecimal monthly_maintenance) {}

    public record BuildingSeed(
            @NotBlank @Size(max = 80) String name,
            @NotEmpty @Valid List<FlatSeed> flats) {}

    public record SocietyRegisterRequest(
            @NotBlank @Size(min = 20, max = 256) String token,
            @NotBlank @Size(min = 3, max = 255) String society_name,
            @NotBlank @Size(min = 3, max = 100) @Pattern(regexp = "^[a-z0-9]+(?:-[a-z0-9]+)*$", message = "Slug must be lowercase alphanumeric with hyphens") String society_slug,
            @Size(max = 100) String registration_number,
            @Size(max = 1000) String address,
            @Size(max = 100) String upi_id,
            @NotEmpty @Valid List<BuildingSeed> buildings,
            @NotBlank @Size(min = 2, max = 255) String admin_name,
            @NotBlank @Email @Size(max = 255) String admin_email,
            @NotBlank @Size(min = 12, max = 255) String admin_password) {}
}
