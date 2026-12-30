package com.restaurant.pos.accounting.service;

import com.restaurant.pos.order.domain.Order;
import com.restaurant.pos.order.domain.OrderLine;
import com.restaurant.pos.order.domain.TaxType;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Method;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

class SaleInvoiceDiscountTest {

    private final AccountingPostingService service = new AccountingPostingService(
            mock(AccountingService.class),
            mock(AccountingDefaultsService.class),
            mock(com.restaurant.pos.accounting.repository.AccountingAccountRepository.class),
            mock(com.restaurant.pos.accounting.repository.JournalEntryRepository.class),
            mock(com.restaurant.pos.accounting.repository.PartyLedgerEntryRepository.class),
            mock(com.restaurant.pos.accounting.repository.AccountingPostingJobRepository.class),
            mock(com.restaurant.pos.order.repository.OrderRepository.class),
            mock(com.restaurant.pos.invoice.repository.InvoiceRepository.class),
            mock(com.restaurant.pos.common.context.TimezoneResolver.class),
            mock(com.restaurant.pos.order.repository.PaymentRepository.class),
            mock(com.restaurant.pos.order.repository.PaymentSplitRepository.class),
            mock(com.restaurant.pos.product.repository.ProductRepository.class),
            mock(com.restaurant.pos.category.repository.ExpenseCategoryRepository.class),
            mock(com.restaurant.pos.inventory.repository.StockAdjustmentRepository.class),
            mock(com.restaurant.pos.expense.repository.ExpenseRepository.class),
            mock(org.springframework.transaction.PlatformTransactionManager.class),
            new com.restaurant.pos.common.service.CurrencyScaleService(
                    mock(com.restaurant.pos.purchasing.repository.CurrencyRepository.class)),
            mock(com.restaurant.pos.costing.query.CostingQueryService.class));

    /** Two units at 150 plus 5% tax on top. POS stores the line gross with tax, QR and delivery without. */
    private BigDecimal discountOf(String lineGross, String taxable) throws Exception {
        OrderLine line = OrderLine.builder()
                .quantity(new BigDecimal("2"))
                .unitPriceExTax(new BigDecimal("150"))
                .grossLineAmount(new BigDecimal(lineGross))
                .taxableAmount(new BigDecimal(taxable))
                .taxRate(new BigDecimal("5"))
                .taxType(TaxType.EXCLUSIVE)
                .build();
        Order order = Order.builder().lines(new ArrayList<>(List.of(line))).build();
        Method method = AccountingPostingService.class.getDeclaredMethod("effectiveInvoiceDiscount", Order.class, int.class);
        method.setAccessible(true);
        return (BigDecimal) method.invoke(service, order, 2);
    }

    @Test
    void taxOnTopIsNotADiscount() throws Exception {
        assertThat(discountOf("315", "300")).isEqualByComparingTo("0");
        assertThat(discountOf("300", "300")).isEqualByComparingTo("0");
    }

    @Test
    void aRealDiscountIsStillReportedWithoutTax() throws Exception {
        assertThat(discountOf("315", "270")).isEqualByComparingTo("30");
        assertThat(discountOf("300", "270")).isEqualByComparingTo("30");
    }
}
