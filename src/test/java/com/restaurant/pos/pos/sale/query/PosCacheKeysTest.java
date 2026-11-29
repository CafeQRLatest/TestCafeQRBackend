package com.restaurant.pos.pos.sale.query;

import com.restaurant.pos.product.domain.ProductChannel;
import org.junit.jupiter.api.Test;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class PosCacheKeysTest {

    private final UUID clientId = UUID.randomUUID();
    private final UUID orgId = UUID.randomUUID();
    private final UUID categoryId = UUID.randomUUID();

    @Test
    void productPageKeyDiffersByChannel() {
        String table = PosCacheKeys.productPage(clientId, orgId, 3L, categoryId, "tea", 50, null, ProductChannel.TABLE);
        String takeaway = PosCacheKeys.productPage(clientId, orgId, 3L, categoryId, "tea", 50, null, ProductChannel.TAKEAWAY);

        assertThat(table).isNotEqualTo(takeaway);
        assertThat(table).startsWith(PosCacheKeys.PREFIX_PRODUCT_PAGE);
        assertThat(takeaway).startsWith(PosCacheKeys.PREFIX_PRODUCT_PAGE);
    }

    @Test
    void productSearchKeyDiffersByChannel() {
        String table = PosCacheKeys.productSearch(clientId, orgId, 3L, categoryId, "tea", 20, ProductChannel.TABLE);
        String takeaway = PosCacheKeys.productSearch(clientId, orgId, 3L, categoryId, "tea", 20, ProductChannel.TAKEAWAY);

        assertThat(table).isNotEqualTo(takeaway);
        assertThat(table).startsWith(PosCacheKeys.PREFIX_PRODUCT_SEARCH);
    }

    @Test
    void everyChannelGetsItsOwnProductPageKey() {
        long distinct = java.util.Arrays.stream(ProductChannel.values())
                .map(c -> PosCacheKeys.productPage(clientId, orgId, 1L, null, null, 50, "cursor", c))
                .distinct()
                .count();
        assertThat(distinct).isEqualTo(ProductChannel.values().length);
    }
}
