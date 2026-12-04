package in.pearlsociety.payment;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;
import java.time.LocalDate;

public final class PaymentDtos {
    private PaymentDtos() {}

    public record ApproveSubmissionRequest(
            Long bank_transaction_id,
            @Size(max = 1000) String notes,
            @Size(max = 100) String verified_utr,
            @DecimalMin(value = "0.01", message = "Verified amount must be positive") BigDecimal verified_amount,
            LocalDate verified_date) {
        public ApproveSubmissionRequest(Long bank_transaction_id, String notes) {
            this(bank_transaction_id, notes, null, null, null);
        }
    }

    public record RejectSubmissionRequest(
            @NotBlank(message = "Rejection reason is required") @Size(max = 1000) String reason) {}
}
