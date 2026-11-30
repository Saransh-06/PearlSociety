package in.pearlsociety.payment;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public final class PaymentDtos {
    private PaymentDtos() {}

    public record ApproveSubmissionRequest(
            Long bank_transaction_id,
            @Size(max = 1000) String notes) {}

    public record RejectSubmissionRequest(
            @NotBlank(message = "Rejection reason is required") @Size(max = 1000) String reason) {}
}
