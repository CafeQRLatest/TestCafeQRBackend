package com.restaurant.pos.product.domain;

import org.junit.jupiter.api.Test;

import java.util.EnumSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProductChannelTest {

    @Test
    void parseList_ignoresUnknownsAndIsCaseInsensitive() {
        assertEquals(Set.of(ProductChannel.QR_SCAN, ProductChannel.DELIVERY),
                ProductChannel.parseList(" qr_scan , FOO,delivery"));
    }

    @Test
    void parseList_nullOrBlankIsEmpty() {
        assertTrue(ProductChannel.parseList(null).isEmpty());
        assertTrue(ProductChannel.parseList("").isEmpty());
    }

    @Test
    void toCsv_usesEnumOrderAndNullWhenEmpty() {
        assertEquals("DELIVERY,TABLE", ProductChannel.toCsv(Set.of(ProductChannel.TABLE, ProductChannel.DELIVERY)));
        assertNull(ProductChannel.toCsv(EnumSet.noneOf(ProductChannel.class)));
    }

    @Test
    void fromFulfillmentType_mapsKnownTypesAndDefaultsToTakeaway() {
        assertEquals(ProductChannel.TABLE, ProductChannel.fromFulfillmentType("DINE_IN"));
        assertEquals(ProductChannel.TAKEAWAY, ProductChannel.fromFulfillmentType("TAKEAWAY"));
        assertEquals(ProductChannel.DELIVERY, ProductChannel.fromFulfillmentType("DELIVERY"));
        assertEquals(ProductChannel.TAKEAWAY, ProductChannel.fromFulfillmentType(null));
        assertEquals(ProductChannel.TAKEAWAY, ProductChannel.fromFulfillmentType("junk"));
    }
}
