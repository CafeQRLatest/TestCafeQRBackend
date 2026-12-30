package com.restaurant.pos.costing.query;

import com.restaurant.pos.costing.command.CostingService;
import com.restaurant.pos.costing.domain.CostingMethod;
import com.restaurant.pos.costing.dto.CostDetailReportDto;
import com.restaurant.pos.product.domain.Product;
import com.restaurant.pos.product.domain.ProductRecipe;
import com.restaurant.pos.product.domain.VariantOption;
import com.restaurant.pos.product.domain.VariantPricing;
import com.restaurant.pos.product.repository.ProductRepository;
import com.restaurant.pos.product.repository.VariantPricingRepository;
import com.restaurant.pos.costing.repository.ProductCostRepository;
import com.restaurant.pos.inventory.domain.StockLedger;
import com.restaurant.pos.inventory.repository.StockAdjustmentRepository;
import com.restaurant.pos.inventory.repository.StockLedgerRepository;
import com.restaurant.pos.inventory.repository.StockTransferRepository;
import com.restaurant.pos.order.repository.OrderRepository;
import com.restaurant.pos.product.repository.VariantOptionRepository;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyIterable;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CostDetailReportServiceTest {

    private final UUID org = UUID.randomUUID();
    private final UUID product = UUID.randomUUID();
    private final UUID whA = UUID.randomUUID();
    private final UUID whB = UUID.randomUUID();

    private StockLedgerRepository ledgerRepository;
    private Product productEntity = Product.builder().build();
    private List<VariantPricing> variantPricings = List.of();
    private List<VariantOption> variantOptions = List.of();

    private StockLedger row(UUID wh, String type, String qty, String unit, String before, String after, int minute) {
        BigDecimal q = new BigDecimal(qty);
        BigDecimal u = new BigDecimal(unit);
        return StockLedger.builder()
                .id(UUID.randomUUID())
                .orgId(org)
                .productId(product)
                .warehouseId(wh)
                .transactionType(type)
                .quantityChange(q)
                .balanceAfterTransaction(BigDecimal.ZERO)
                .unitCost(u)
                .totalCost(u.multiply(q))
                .costBefore(before != null ? new BigDecimal(before) : null)
                .costAfter(after != null ? new BigDecimal(after) : null)
                .transactionDate(LocalDateTime.of(2026, 11, 1, 10, minute))
                .build();
    }

    private CostDetailReportService service(List<StockLedger> rows) {
        StockLedgerRepository ledger = mock(StockLedgerRepository.class);
        when(ledger.findByOrgIdAndProductIdAndTransactionDateBetweenOrderByTransactionDateAsc(any(), any(), any(), any()))
                .thenReturn(rows);
        ProductCostRepository costs = mock(ProductCostRepository.class);
        when(costs.findCurrent(any(), any(), any())).thenReturn(Optional.empty());
        OrderRepository orders = mock(OrderRepository.class);
        when(orders.findAllById(anyIterable())).thenReturn(List.of());
        StockTransferRepository transfers = mock(StockTransferRepository.class);
        when(transfers.findAllById(anyIterable())).thenReturn(List.of());
        StockAdjustmentRepository adjustments = mock(StockAdjustmentRepository.class);
        when(adjustments.findAllById(anyIterable())).thenReturn(List.of());
        VariantOptionRepository variants = mock(VariantOptionRepository.class);
        when(variants.findAllById(anyIterable())).thenReturn(variantOptions);
        CostingService costing = mock(CostingService.class);
        when(costing.resolveMethod(any(), any())).thenReturn(CostingMethod.LAST_PO);
        ProductRepository products = mock(ProductRepository.class);
        when(products.findById(any())).thenReturn(Optional.of(productEntity));
        VariantPricingRepository pricings = mock(VariantPricingRepository.class);
        when(pricings.findByProductId(any())).thenReturn(variantPricings);
        this.ledgerRepository = ledger;
        return new CostDetailReportService(ledger, costs, orders, transfers, adjustments, variants,
                costing, products, pricings);
    }

    @Test
    void totalsInAndOutAndOpeningClosingCost() {
        CostDetailReportDto report = service(List.of(
                row(whA, "PURCHASE_RECEIPT", "10", "100", "0", "100", 1),
                row(whA, "PURCHASE_RECEIPT", "10", "120", "100", "110", 2),
                row(whA, "SALE_DEDUCTION", "-4", "110", "110", "110", 3)))
                .report(null, org, product, null, null, null, null);

        assertThat(report.getLines()).hasSize(3);
        assertThat(report.getOpeningCost()).isEqualByComparingTo("0");
        assertThat(report.getClosingCost()).isEqualByComparingTo("110");
        assertThat(report.getQtyIn()).isEqualByComparingTo("20");
        assertThat(report.getQtyOut()).isEqualByComparingTo("4");
        assertThat(report.getValueIn()).isEqualByComparingTo("2200");
        assertThat(report.getValueOut()).isEqualByComparingTo("440");
    }

    @Test
    void warehouseFilterLimitsLinesButCostStaysOrgWide() {
        CostDetailReportDto report = service(List.of(
                row(whA, "PURCHASE_RECEIPT", "10", "100", "0", "100", 1),
                row(whB, "PURCHASE_RECEIPT", "10", "120", "100", "110", 2)))
                .report(null, org, product, null, whA, null, null);

        assertThat(report.getLines()).hasSize(1);
        assertThat(report.getQtyIn()).isEqualByComparingTo("10");
        assertThat(report.getClosingCost()).isEqualByComparingTo("110");
    }

    @Test
    void quietPeriodCarriesForwardTheCostFromBeforeIt() {
        CostDetailReportService service = service(List.of());
        when(ledgerRepository
                .findFirstByOrgIdAndProductIdAndVariantIdIsNullAndCostAfterIsNotNullAndTransactionDateBeforeOrderByTransactionDateDesc(
                        any(), any(), any()))
                .thenReturn(Optional.of(row(whA, "PURCHASE_RECEIPT", "10", "100", "0", "100", 1)));

        CostDetailReportDto report = service.report(null, org, product, null, null, null, null);

        assertThat(report.getOpeningCost()).isEqualByComparingTo("100");
        assertThat(report.getClosingCost()).isEqualByComparingTo("100");
    }

    @Test
    void methodComesFromTheBranchSettingEvenWithoutACostRecord() {
        CostDetailReportDto report = service(List.of()).report(null, org, product, null, null, null, null);

        assertThat(report.getCostingMethod()).isEqualTo("LAST_PO");
    }

    @Test
    void tellsTheScreenAboutRecipeItemsAndVariants() {
        ProductRecipe recipe = ProductRecipe.builder().isActive(true).build();
        productEntity = Product.builder().recipeLines(List.of(recipe)).build();
        VariantOption large = VariantOption.builder().id(UUID.randomUUID()).name("Large").build();
        variantPricings = List.of(VariantPricing.builder().variantOption(large).build());

        CostDetailReportDto report = service(List.of()).report(null, org, product, null, null, null, null);

        assertThat(report.isRecipeItem()).isTrue();
        assertThat(report.getVariants()).extracting(CostDetailReportDto.Variant::getName).containsExactly("Large");
    }

    @Test
    void listsVariantsFromStockHistoryWhenTheProductHasNoVariantPricing() {
        VariantOption full = VariantOption.builder().id(UUID.randomUUID()).name("Full").build();
        variantOptions = List.of(full);
        CostDetailReportService service = service(List.of());
        when(ledgerRepository.findVariantIds(org, product)).thenReturn(List.of(full.getId()));

        CostDetailReportDto report = service.report(null, org, product, null, null, null, null);

        assertThat(report.getVariants()).extracting(CostDetailReportDto.Variant::getName).containsExactly("Full");
    }

    @Test
    void uncostedLegacyMovementsAreFlagged() {
        CostDetailReportDto report = service(List.of(
                row(whA, "SALE", "-2", "0", null, null, 1)))
                .report(null, org, product, null, null, null, null);

        assertThat(report.getLines().get(0).isCosted()).isFalse();
        assertThat(report.getOpeningCost()).isNull();
    }

    @Test
    void transferBetweenTwoWarehousesOfTheBranchIsNotCountedInTotals() {
        UUID transfer = UUID.randomUUID();
        StockLedger out = row(whA, "TRANSFER_OUT", "-4", "100", "100", "100", 2);
        out.setReferenceId(transfer);
        StockLedger in = row(whB, "TRANSFER_IN", "4", "100", "100", "100", 3);
        in.setReferenceId(transfer);
        List<StockLedger> rows = List.of(row(whA, "PURCHASE_RECEIPT", "10", "100", "0", "100", 1), out, in);

        CostDetailReportDto all = service(rows).report(null, org, product, null, null, null, null);
        assertThat(all.getLines()).hasSize(3);
        assertThat(all.getQtyIn()).isEqualByComparingTo("10");
        assertThat(all.getQtyOut()).isEqualByComparingTo("0");
        assertThat(all.getLines()).filteredOn(l -> l.isInternalTransfer()).hasSize(2);

        CostDetailReportDto source = service(rows).report(null, org, product, null, whA, null, null);
        assertThat(source.getQtyOut()).isEqualByComparingTo("4");
    }
}
