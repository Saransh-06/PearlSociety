package in.pearlsociety.invoice;

import in.pearlsociety.common.ApiResponse;
import in.pearlsociety.invoice.InvoiceDtos.CreateBillRequest;
import in.pearlsociety.invoice.InvoiceDtos.CreateInvoiceRequest;
import in.pearlsociety.invoice.InvoiceDtos.GenerateInvoicesRequest;
import in.pearlsociety.invoice.InvoiceDtos.ManualSettleInvoiceRequest;
import in.pearlsociety.invoice.InvoiceDtos.PreviewBillRequest;
import in.pearlsociety.invoice.InvoiceDtos.ReminderRequest;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1/admin/societies/{societyId}")
public class InvoiceAdminController {
    private final InvoiceService invoiceService;
    private final ReminderService reminderService;

    public InvoiceAdminController(InvoiceService invoiceService) {
        this(invoiceService, null);
    }

    @Autowired
    public InvoiceAdminController(InvoiceService invoiceService, @Autowired(required = false) ReminderService reminderService) {
        this.invoiceService = invoiceService;
        this.reminderService = reminderService;
    }

    @PostMapping("/invoices")
    public ResponseEntity<ApiResponse<?>> createInvoice(Authentication auth, @PathVariable long societyId,
                                                        @Valid @RequestBody CreateInvoiceRequest body, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(invoiceService.createInvoice(actorId, societyId, body,
                        request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id")));
    }

    @PostMapping("/invoices/generate")
    public ApiResponse<?> generateMonthly(Authentication auth, @PathVariable long societyId,
                                          @Valid @RequestBody GenerateInvoicesRequest body, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(invoiceService.generateMonthlyInvoices(actorId, societyId, body,
                request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id"));
    }

    @GetMapping("/invoices")
    public ApiResponse<?> listInvoices(Authentication auth, @PathVariable long societyId,
                                       @RequestParam(required = false) String billing_period,
                                       @RequestParam(required = false) String status,
                                       @RequestParam(required = false) Long flat_id,
                                       @RequestParam(defaultValue = "1") int page,
                                       @RequestParam(defaultValue = "20") int page_size,
                                       HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(invoiceService.listAdminInvoices(actorId, societyId, billing_period, status, flat_id, page, page_size),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/dashboard")
    public ApiResponse<?> dashboard(Authentication auth, @PathVariable long societyId,
                                    @RequestParam(required = false) String billing_period,
                                    HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(invoiceService.getAdminDashboard(actorId, societyId, billing_period),
                request.getHeader("X-Request-Id"));
    }

    @GetMapping("/flats/summary")
    public ApiResponse<?> flatsSummary(Authentication auth, @PathVariable long societyId, HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(invoiceService.getAdminFlatsSummary(actorId, societyId), request.getHeader("X-Request-Id"));
    }

    @PostMapping("/invoices/{invoiceId}/settle")
    public ApiResponse<?> manualSettle(Authentication auth, @PathVariable long societyId,
                                       @PathVariable long invoiceId,
                                       @Valid @RequestBody ManualSettleInvoiceRequest body,
                                       HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(invoiceService.manualSettleInvoice(actorId, societyId, invoiceId, body,
                request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id"));
    }

    @PostMapping("/bills/preview")
    public ApiResponse<?> previewBill(Authentication auth, @PathVariable long societyId,
                                      @Valid @RequestBody PreviewBillRequest body,
                                      HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ApiResponse.ok(invoiceService.previewBill(actorId, societyId, body), request.getHeader("X-Request-Id"));
    }

    @PostMapping("/bills")
    public ResponseEntity<ApiResponse<?>> createBill(Authentication auth, @PathVariable long societyId,
                                                     @Valid @RequestBody CreateBillRequest body,
                                                     HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(ApiResponse.ok(invoiceService.createBill(actorId, societyId, body,
                        request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id")));
    }

    @PostMapping("/reminders/preview")
    public ApiResponse<?> previewReminder(Authentication auth, @PathVariable long societyId,
                                          @Valid @RequestBody ReminderRequest body,
                                          HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        if (reminderService == null) {
            throw new in.pearlsociety.auth.AuthException(HttpStatus.SERVICE_UNAVAILABLE, "REMINDER_UNAVAILABLE", "Reminder service unavailable");
        }
        return ApiResponse.ok(reminderService.previewReminder(actorId, societyId, body.flat_id(), body.invoice_ids(), body.message()),
                request.getHeader("X-Request-Id"));
    }

    @PostMapping("/reminders")
    public ApiResponse<?> sendReminder(Authentication auth, @PathVariable long societyId,
                                       @Valid @RequestBody ReminderRequest body,
                                       HttpServletRequest request) {
        long actorId = ((Number) auth.getPrincipal()).longValue();
        if (reminderService == null) {
            throw new in.pearlsociety.auth.AuthException(HttpStatus.SERVICE_UNAVAILABLE, "REMINDER_UNAVAILABLE", "Reminder service unavailable");
        }
        return ApiResponse.ok(reminderService.sendReminder(actorId, societyId, body.flat_id(), body.invoice_ids(), body.message(),
                request.getHeader("X-Request-Id"), request.getRemoteAddr()), request.getHeader("X-Request-Id"));
    }
}
