package com.restaurant.pos.inventory.command;

import com.restaurant.pos.accounting.service.AccountingPostingService;
import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.common.service.BranchContextService;
import com.restaurant.pos.common.tenant.TenantContext;
import com.restaurant.pos.costing.command.CostingService;
import com.restaurant.pos.costing.domain.CostResult;
import com.restaurant.pos.inventory.domain.StockAdjustment;
import com.restaurant.pos.inventory.domain.StockAdjustmentLine;
import com.restaurant.pos.inventory.domain.StockLedger;
import com.restaurant.pos.inventory.domain.StockTransfer;
import com.restaurant.pos.inventory.domain.StockTransferLine;
import com.restaurant.pos.inventory.repository.StockTransferRepository;
import com.restaurant.pos.inventory.repository.StockAdjustmentRepository;
import com.restaurant.pos.inventory.repository.StockLedgerRepository;
import com.restaurant.pos.inventory.repository.StockSnapshotRepository;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class InventoryAdjustmentPostingTest {

    @Mock private StockLedgerRepository stockLedgerRepository;
    @Mock private StockSnapshotRepository stockSnapshotRepository;
    @Mock private StockAdjustmentRepository stockAdjustmentRepository;
    @Mock private AccountingPostingService accountingPostingService;
    @Mock private BranchContextService branchContext;
    @Mock private CostingService costingService;
    @Mock private com.restaurant.pos.product.repository.ProductRepository productRepository;

    @Mock private StockTransferRepository stockTransferRepository;
    @Mock private com.restaurant.pos.warehouse.repository.WarehouseRepository warehouseRepository;

    @InjectMocks private InventoryCommandService service;

    private final UUID id = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID warehouseId = UUID.randomUUID();
    private final UUID productId = UUID.randomUUID();

    @BeforeEach
    void setUp() {
        TenantContext.setCurrentTenant(UUID.randomUUID());
        when(branchContext.requireWriteOrgId(any())).thenReturn(orgId);
        when(stockAdjustmentRepository.save(any())).thenAnswer(i -> i.getArgument(0));
        when(costingService.applyMovement(any(), any(), any(), any(), any(), any(), any(), any()))
                .thenReturn(new CostResult(BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN, BigDecimal.TEN));
    }

    @AfterEach
    void tearDown() {
        TenantContext.clear();
    }

    private StockAdjustment adjustment(String status, String quantity) {
        StockAdjustmentLine line = new StockAdjustmentLine();
        line.setProductId(productId);
        line.setQuantityChange(new BigDecimal(quantity));
        line.setUnitCost(BigDecimal.TEN);
        return StockAdjustment.builder()
                .id(id).orgId(orgId).warehouseId(warehouseId).adjustmentNumber("SA-1").reason("AUDIT")
                .status(status).lines(new ArrayList<>(List.of(line)))
                .build();
    }

    private void stored(String status) {
        when(stockAdjustmentRepository.findById(id)).thenReturn(Optional.of(adjustment(status, "5")));
    }

    @Test
    void completedAdjustmentCannotGoBackToDraft() {
        stored("COMPLETED");

        assertThatThrownBy(() -> service.saveAdjustment(adjustment("DRAFT", "5")))
                .isInstanceOf(BusinessException.class);
        verify(stockAdjustmentRepository, never()).save(any());
    }

    @Test
    void completedAdjustmentCannotBeEdited() {
        stored("COMPLETED");

        assertThatThrownBy(() -> service.saveAdjustment(adjustment("COMPLETED", "50")))
                .isInstanceOf(BusinessException.class);
        verify(stockAdjustmentRepository, never()).save(any());
    }

    @Test
    void cancelledAdjustmentCannotBeExecutedAgain() {
        stored("CANCELLED");

        assertThatThrownBy(() -> service.saveAdjustment(adjustment("COMPLETED", "5")))
                .isInstanceOf(BusinessException.class);
        verify(stockLedgerRepository, never()).save(any());
    }

    @Test
    void voidReversesTheQuantityThatWasPostedNotTheOneSentWithTheRequest() {
        stored("COMPLETED");

        StockAdjustment result = service.saveAdjustment(adjustment("CANCELLED", "50"));

        ArgumentCaptor<StockLedger> ledger = ArgumentCaptor.forClass(StockLedger.class);
        verify(stockLedgerRepository).save(ledger.capture());
        assertThat(ledger.getValue().getQuantityChange()).isEqualByComparingTo("-5");
        assertThat(result.getStatus()).isEqualTo("CANCELLED");
    }

    @Test
    void draftStillPostsOnceWhenCompleted() {
        stored("DRAFT");

        service.saveAdjustment(adjustment("COMPLETED", "5"));

        verify(stockLedgerRepository).save(any());
    }

    private StockTransfer transfer(String status, String quantity) {
        StockTransferLine line = new StockTransferLine();
        line.setProductId(productId);
        line.setTransferQuantity(new BigDecimal(quantity));
        return StockTransfer.builder()
                .id(id).orgId(orgId).sourceWarehouseId(warehouseId).destWarehouseId(UUID.randomUUID())
                .transferNumber("ST-1").status(status).lines(new ArrayList<>(List.of(line)))
                .build();
    }

    private void storedTransfer(String status) {
        when(stockTransferRepository.findById(id)).thenReturn(Optional.of(transfer(status, "5")));
        when(stockTransferRepository.save(any())).thenAnswer(i -> i.getArgument(0));
    }

    @Test
    void completedTransferCannotGoBackToDraft() {
        storedTransfer("COMPLETED");

        assertThatThrownBy(() -> service.saveTransfer(transfer("DRAFT", "5")))
                .isInstanceOf(BusinessException.class);
        verify(stockTransferRepository, never()).save(any());
    }

    @Test
    void cancelledTransferCannotBeExecutedAgain() {
        storedTransfer("CANCELLED");

        assertThatThrownBy(() -> service.saveTransfer(transfer("COMPLETED", "5")))
                .isInstanceOf(BusinessException.class);
        verify(stockLedgerRepository, never()).save(any());
    }

    @Test
    void transferVoidReversesThePostedQuantity() {
        storedTransfer("COMPLETED");

        service.saveTransfer(transfer("CANCELLED", "50"));

        ArgumentCaptor<StockLedger> ledger = ArgumentCaptor.forClass(StockLedger.class);
        verify(stockLedgerRepository, org.mockito.Mockito.times(2)).save(ledger.capture());
        assertThat(ledger.getAllValues()).extracting(l -> l.getQuantityChange().intValueExact())
                .containsExactlyInAnyOrder(5, -5);
    }
}
