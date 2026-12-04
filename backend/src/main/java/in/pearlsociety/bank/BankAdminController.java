package in.pearlsociety.bank;

import in.pearlsociety.common.ApiResponse;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequestMapping("/api/v1/admin/societies/{societyId}")
public class BankAdminController {

    private final BankImportService bankImportService;

    public BankAdminController(BankImportService bankImportService) {
        this.bankImportService = bankImportService;
    }

    @PostMapping(value = "/bank-statements/import", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    public ResponseEntity<ApiResponse<?>> importStatement(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam("file") MultipartFile file,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(bankImportService.importStatement(
                        actorId, societyId, file, request.getHeader("X-Request-Id"), request.getRemoteAddr()),
                        request.getHeader("X-Request-Id")));
    }

    @GetMapping("/bank-statements")
    public ApiResponse<?> listImports(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int page_size,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(bankImportService.listImports(actorId, societyId, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/bank-transactions")
    public ApiResponse<?> listTransactions(
            Authentication auth,
            @PathVariable long societyId,
            @RequestParam(required = false) Boolean is_consumed,
            @RequestParam(required = false) Boolean is_confirmed,
            @RequestParam(required = false) Long import_id,
            @RequestParam(required = false) String utr,
            @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "20") int page_size,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(bankImportService.listBankTransactions(
                actorId, societyId, is_consumed, is_confirmed, import_id, utr, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    public record ConfirmImportRequest(
            Boolean acknowledge_receipt_credit,
            Boolean acknowledge_circular_proof) {}

    @PostMapping("/bank-statements/{importId}/confirm")
    public ApiResponse<?> confirmImport(
            Authentication auth,
            @PathVariable long societyId,
            @PathVariable long importId,
            @RequestBody(required = false) ConfirmImportRequest body,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        boolean ackReceipt = body != null && Boolean.TRUE.equals(body.acknowledge_receipt_credit());
        boolean ackCircular = body != null && Boolean.TRUE.equals(body.acknowledge_circular_proof());
        return ApiResponse.ok(bankImportService.confirmImport(
                actorId, societyId, importId, ackReceipt, ackCircular,
                request.getHeader("X-Request-Id"), request.getRemoteAddr()),
                request.getHeader("X-Request-Id"));
    }

    public record UpdateBankTransactionRequest(
            String raw_utr,
            java.math.BigDecimal amount,
            java.time.LocalDate transaction_date,
            String payer_name) {}

    @PatchMapping("/bank-transactions/{txId}")
    public ApiResponse<?> updateTransaction(
            Authentication auth,
            @PathVariable long societyId,
            @PathVariable long txId,
            @RequestBody UpdateBankTransactionRequest body,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(bankImportService.updateBankTransaction(
                actorId, societyId, txId, body.raw_utr(), body.amount(), body.transaction_date(),
                body.payer_name(), request.getHeader("X-Request-Id"), request.getRemoteAddr()),
                request.getHeader("X-Request-Id"));
    }

    @DeleteMapping("/bank-transactions/{txId}")
    public ApiResponse<?> deleteTransaction(
            Authentication auth,
            @PathVariable long societyId,
            @PathVariable long txId,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(bankImportService.deleteUnconfirmedBankTransaction(
                actorId, societyId, txId, request.getHeader("X-Request-Id"), request.getRemoteAddr()),
                request.getHeader("X-Request-Id"));
    }

    @PostMapping("/bank-statements/{importId}/retry-reconcile")
    public ApiResponse<?> retryReconcile(
            Authentication auth,
            @PathVariable long societyId,
            @PathVariable long importId,
            HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(bankImportService.retryImportReconciliation(
                actorId, societyId, importId, request.getHeader("X-Request-Id"), request.getRemoteAddr()),
                request.getHeader("X-Request-Id"));
    }
}
