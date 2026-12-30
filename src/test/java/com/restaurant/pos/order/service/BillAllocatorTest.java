package com.restaurant.pos.order.service;

import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.order.dto.OrderSettleRequest.PaymentSplitRequest;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class BillAllocatorTest {

    private static List<BigDecimal> money(String... values) {
        return java.util.Arrays.stream(values).map(BigDecimal::new).toList();
    }

    private static PaymentSplitRequest tender(String method, String amount) {
        PaymentSplitRequest split = new PaymentSplitRequest();
        split.setPaymentMethod(method);
        split.setAmount(new BigDecimal(amount));
        split.setReferenceNo("REF-" + method);
        return split;
    }

    private static List<String> describe(List<PaymentSplitRequest> splits) {
        return splits.stream().map(s -> s.getPaymentMethod() + " " + s.getAmount().toPlainString()).toList();
    }

    @Test
    void discountIsProportionalAndRemainderGoesToLargest() {
        assertThat(BillAllocator.splitDiscount(money("100.00", "200.00"), new BigDecimal("10.00"), 2))
                .containsExactly(new BigDecimal("3.33"), new BigDecimal("6.67"));
    }

    @Test
    void discountAlwaysSumsExactly() {
        assertThat(BillAllocator.splitDiscount(money("10.00", "10.00", "10.00"), new BigDecimal("1.00"), 2)
                .stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("1.00");
    }

    @Test
    void threeDecimalScaleSumsExactly() {
        assertThat(BillAllocator.splitDiscount(money("1.000", "1.000", "1.000"), new BigDecimal("0.100"), 3)
                .stream().reduce(BigDecimal.ZERO, BigDecimal::add)).isEqualByComparingTo("0.100");
    }

    @Test
    void discountAboveTotalThrows() {
        assertThatThrownBy(() -> BillAllocator.splitDiscount(money("5.00", "5.00"), new BigDecimal("10.01"), 2))
                .isInstanceOf(BusinessException.class);
    }

    @Test
    void largestIndexTakesFirstOnTie() {
        assertThat(BillAllocator.largestIndex(money("5", "9", "9"))).isEqualTo(1);
    }

    @Test
    void tendersFillInOrder() {
        var filled = BillAllocator.fillTenders(money("600", "400"), List.of(tender("CASH", "500"), tender("CARD", "500")));

        assertThat(describe(filled.get(0))).containsExactly("CASH 500", "CARD 100");
        assertThat(describe(filled.get(1))).containsExactly("CARD 400");
        assertThat(filled).allSatisfy(order -> assertThat(order).allSatisfy(s -> assertThat(s.getReferenceNo()).isNull()));
    }

    @Test
    void zeroPayableOrderGetsNoTender() {
        var filled = BillAllocator.fillTenders(money("0", "400"), List.of(tender("CASH", "400")));

        assertThat(filled.get(0)).isEmpty();
        assertThat(describe(filled.get(1))).containsExactly("CASH 400");
    }

    @Test
    void shortOrExcessTenderThrows() {
        assertThatThrownBy(() -> BillAllocator.fillTenders(money("600"), List.of(tender("CASH", "599"))))
                .isInstanceOf(BusinessException.class);
        assertThatThrownBy(() -> BillAllocator.fillTenders(money("600"), List.of(tender("CASH", "601"))))
                .isInstanceOf(BusinessException.class);
    }
}
