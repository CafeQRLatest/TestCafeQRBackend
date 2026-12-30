package com.restaurant.pos.order.controller;

import com.restaurant.pos.common.dto.ApiResponse;
import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.common.idempotency.IdempotencyGuard;
import com.restaurant.pos.common.security.StaffAccess;
import com.restaurant.pos.order.dto.BillPreviewRequest;
import com.restaurant.pos.order.dto.BillResponse;
import com.restaurant.pos.order.dto.BillSettleRequest;
import com.restaurant.pos.order.service.BillService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

@StaffAccess
@RestController
@RequestMapping("/api/v1/bills")
@RequiredArgsConstructor
@Tag(name = "Merge bill", description = "One payment for several running orders.")
public class BillController {

    private final BillService billService;
    private final IdempotencyGuard idempotencyGuard;

    @PostMapping("/preview")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN', 'MANAGER', 'STAFF') or hasAuthority('ORDER_SETTLE')")
    @Operation(summary = "Preview a merged bill")
    public ResponseEntity<ApiResponse<BillResponse>> preview(@RequestBody BillPreviewRequest request) {
        return ResponseEntity.ok(ApiResponse.success(billService.preview(request)));
    }

    @GetMapping("/{id}")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN', 'MANAGER', 'STAFF') or hasAuthority('ORDER_SETTLE')")
    @Operation(summary = "Get a merged bill")
    public ResponseEntity<ApiResponse<BillResponse>> get(@PathVariable UUID id) {
        return ResponseEntity.ok(ApiResponse.success(billService.get(id)));
    }

    @PostMapping("/print")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN', 'MANAGER', 'STAFF') or hasAuthority('ORDER_SETTLE')")
    @Operation(summary = "Queue one printed bill for the merged orders")
    public ResponseEntity<ApiResponse<Void>> print(@RequestBody BillPreviewRequest request) {
        billService.print(request);
        return ResponseEntity.ok(ApiResponse.success(null));
    }

    @PostMapping("/settle")
    @PreAuthorize("hasAnyRole('SUPER_ADMIN', 'ADMIN', 'MANAGER', 'STAFF') or hasAuthority('ORDER_SETTLE')")
    @Operation(summary = "Settle a merged bill", description = "All orders complete together, or none do.")
    public ResponseEntity<ApiResponse<BillResponse>> settle(
            @RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
            @RequestBody BillSettleRequest request) {
        if (idempotencyKey == null || idempotencyKey.isBlank()) {
            throw new BusinessException("Idempotency-Key header is required to settle a merged bill.");
        }
        if (request.getOrderIds() == null || request.getOrderIds().isEmpty()) {
            throw new BusinessException("Select the orders to settle.");
        }
        UUID resource = request.getOrderIds().stream().sorted().findFirst().orElseThrow();
        BillResponse response = idempotencyGuard.execute("settle-bill", resource, idempotencyKey,
                BillResponse.class, () -> billService.settle(request));
        return ResponseEntity.ok(ApiResponse.success(response));
    }
}
