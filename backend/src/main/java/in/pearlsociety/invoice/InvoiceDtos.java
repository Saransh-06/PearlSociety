package in.pearlsociety.invoice;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

public final class InvoiceDtos {
    private InvoiceDtos() {}

    public record CreateInvoiceRequest(
            @NotNull Long flat_id,
            @NotBlank @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])", message = "billing_period must be YYYY-MM") String billing_period,
            @NotNull LocalDate due_date,
            @DecimalMin(value = "0.00", inclusive = true) BigDecimal total_amount,
            @Size(max = 255) String description) {}

    public record GenerateInvoicesRequest(
            @NotBlank @Pattern(regexp = "\\d{4}-(0[1-9]|1[0-2])", message = "billing_period must be YYYY-MM") String billing_period,
            @NotNull LocalDate due_date,
            @Size(max = 255) String description,
            List<Long> flat_ids) {}
}
