package com.restaurant.pos.order.service;

import com.restaurant.pos.common.exception.BusinessException;
import com.restaurant.pos.order.dto.OrderSettleRequest.PaymentSplitRequest;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.List;

/** Divides the money of a merged bill between its orders. */
final class BillAllocator {

    private BillAllocator() {
    }

    /** Shares are proportional to each payable, rounded down; the largest order takes the remainder. */
    static List<BigDecimal> splitDiscount(List<BigDecimal> payables, BigDecimal discount, int scale) {
        BigDecimal total = sum(payables);
        BigDecimal wanted = (discount == null ? BigDecimal.ZERO : discount).setScale(scale, RoundingMode.HALF_UP);
        if (wanted.signum() < 0 || wanted.compareTo(total) > 0) {
            throw new BusinessException("The discount must be between 0 and the bill total.");
        }
        List<BigDecimal> shares = new ArrayList<>();
        for (BigDecimal payable : payables) {
            shares.add(total.signum() == 0
                    ? BigDecimal.ZERO.setScale(scale)
                    : wanted.multiply(payable).divide(total, scale, RoundingMode.DOWN));
        }
        BigDecimal remainder = wanted.subtract(sum(shares));
        int largest = largestIndex(payables);
        shares.set(largest, shares.get(largest).add(remainder));
        return shares;
    }

    static int largestIndex(List<BigDecimal> payables) {
        int largest = 0;
        for (int i = 1; i < payables.size(); i++) {
            if (payables.get(i).compareTo(payables.get(largest)) > 0) {
                largest = i;
            }
        }
        return largest;
    }

    /**
     * Fills the orders in list order from the tenders in list order. Tender references are left out on
     * purpose: a split's reference becomes its payment number, which must not repeat across orders.
     */
    static List<List<PaymentSplitRequest>> fillTenders(List<BigDecimal> payables, List<PaymentSplitRequest> tenders) {
        for (PaymentSplitRequest tender : tenders) {
            if (tender.getAmount() == null || tender.getAmount().signum() < 0) {
                throw new BusinessException("Payment amounts must be zero or more.");
            }
        }
        BigDecimal tendered = sum(tenders.stream().map(PaymentSplitRequest::getAmount).toList());
        if (tendered.compareTo(sum(payables)) != 0) {
            throw new BusinessException("The payments must add up to the bill total.");
        }
        List<List<PaymentSplitRequest>> filled = new ArrayList<>();
        int next = 0;
        BigDecimal left = BigDecimal.ZERO;
        String method = null;
        for (BigDecimal payable : payables) {
            List<PaymentSplitRequest> splits = new ArrayList<>();
            BigDecimal due = payable;
            while (due.signum() > 0) {
                while (left.signum() == 0) {
                    method = tenders.get(next).getPaymentMethod();
                    left = tenders.get(next).getAmount();
                    next++;
                }
                BigDecimal part = due.min(left);
                PaymentSplitRequest split = new PaymentSplitRequest();
                split.setPaymentMethod(method);
                split.setAmount(part);
                splits.add(split);
                due = due.subtract(part);
                left = left.subtract(part);
            }
            filled.add(splits);
        }
        return filled;
    }

    private static BigDecimal sum(List<BigDecimal> values) {
        return values.stream().reduce(BigDecimal.ZERO, BigDecimal::add);
    }
}
