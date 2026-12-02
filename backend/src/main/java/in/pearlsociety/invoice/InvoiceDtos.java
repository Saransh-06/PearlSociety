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

    public record ManualSettleInvoiceRequest(
            @NotNull @DecimalMin(value = "0.01", message = "Settlement amount must be positive") BigDecimal amount,
            @NotBlank @Size(max = 50) String payment_method,
            @NotBlank @Size(max = 100) String reference_number,
            @NotBlank @Size(max = 500) String reason,
            @Size(max = 100) String idempotency_key) {}

    public record PreviewBillRequest(
            @NotBlank @Size(max = 150) String title,
            @NotBlank @Size(max = 50) String category,
            @NotNull @DecimalMin(value = "0.01", message = "Bill amount must be positive") BigDecimal amount,
            @NotNull LocalDate due_date,
            @NotBlank @Pattern(regexp = "single_flat|all_active_flats", message = "applicability must be single_flat or all_active_flats") String applicability,
            Long flat_id) {}

    public record CreateBillRequest(
            @NotBlank @Size(max = 150) String title,
            @NotBlank @Size(max = 50) String category,
            @Size(max = 255) String description,
            @NotNull @DecimalMin(value = "0.01", message = "Bill amount must be positive") BigDecimal amount,
            @NotNull LocalDate due_date,
            @NotBlank @Pattern(regexp = "single_flat|all_active_flats", message = "applicability must be single_flat or all_active_flats") String applicability,
            Long flat_id,
            @Size(max = 100) String idempotency_key) {}

    public record ReminderRequest(
            @NotNull Long flat_id,
            @jakarta.validation.constraints.NotEmpty List<Long> invoice_ids,
            @Size(max = 500) String message) {}
}
