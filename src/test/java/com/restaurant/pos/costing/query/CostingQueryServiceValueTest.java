package com.restaurant.pos.costing.query;

import com.restaurant.pos.costing.repository.ProductCostRepository;
import com.restaurant.pos.inventory.domain.StockLedger;
import com.restaurant.pos.inventory.repository.StockLedgerRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CostingQueryServiceValueTest {

    private final StockLedgerRepository ledger = mock(StockLedgerRepository.class);
    private final CostingQueryService service = new CostingQueryService(ledger, mock(ProductCostRepository.class));
    private final UUID ref = UUID.randomUUID();

    private StockLedger row(String type, String qty, String unit) {
        BigDecimal u = new BigDecimal(unit);
        return StockLedger.builder().referenceId(ref).transactionType(type).unitCost(u)
                .totalCost(u.multiply(new BigDecimal(qty))).costAfter(u).build();
    }

    @Test
    void anOrderWithOneUncostedItemStillReportsTheCostThatIsKnown() {
        when(ledger.findByReferenceIdInAndTransactionTypeIn(any(), any())).thenReturn(List.of(
                row("SALE_DEDUCTION", "-1", "20"), row("SALE_DEDUCTION", "-1", "0")));

        assertThat(service.saleCostByOrder(List.of(ref))).isEmpty();
        assertThat(service.knownSaleCost(List.of(ref)).get(ref)).isEqualByComparingTo("20");
    }

    @Test
    void adjustmentValueComesFromTheStockLedger() {
        when(ledger.findByReferenceIdInAndTransactionTypeIn(any(), any())).thenReturn(List.of(
                row("ADJUSTMENT", "-10000", "0.004")));

        assertThat(service.adjustmentValue(ref).orElseThrow()).isEqualByComparingTo("-40");
    }
}
