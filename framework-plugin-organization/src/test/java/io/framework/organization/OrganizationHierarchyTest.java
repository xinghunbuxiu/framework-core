package io.framework.organization;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.Test;

class OrganizationHierarchyTest {

    @Test
    void rootMustBeMerchant() {
        assertDoesNotThrow(() -> OrganizationHierarchy.requireHostable(null, "MERCHANT"));
        assertThrows(
                IllegalArgumentException.class,
                () -> OrganizationHierarchy.requireHostable(null, "STORE"));
        assertThrows(
                IllegalArgumentException.class,
                () -> OrganizationHierarchy.requireHostable(null, "CENTRAL_WAREHOUSE"));
    }

    @Test
    void storeCannotHostStore() {
        assertThrows(
                IllegalArgumentException.class,
                () -> OrganizationHierarchy.requireHostable("STORE", "STORE"));
        assertDoesNotThrow(() -> OrganizationHierarchy.requireHostable("STORE", "ORGANIZATION"));
    }

    @Test
    void merchantAndOrganizationCanHostCentralFacilities() {
        assertDoesNotThrow(
                () -> OrganizationHierarchy.requireHostable("MERCHANT", "CENTRAL_WAREHOUSE"));
        assertDoesNotThrow(
                () -> OrganizationHierarchy.requireHostable("MERCHANT", "CENTRAL_KITCHEN"));
        assertDoesNotThrow(
                () -> OrganizationHierarchy.requireHostable("ORGANIZATION", "CENTRAL_WAREHOUSE"));
        assertDoesNotThrow(
                () -> OrganizationHierarchy.requireHostable("ORGANIZATION", "CENTRAL_KITCHEN"));
    }

    @Test
    void centralFacilitiesAreLeavesLikeStore() {
        assertDoesNotThrow(
                () -> OrganizationHierarchy.requireHostable("CENTRAL_WAREHOUSE", "ORGANIZATION"));
        assertThrows(
                IllegalArgumentException.class,
                () -> OrganizationHierarchy.requireHostable("CENTRAL_WAREHOUSE", "STORE"));
        assertThrows(
                IllegalArgumentException.class,
                () ->
                        OrganizationHierarchy.requireHostable(
                                "CENTRAL_KITCHEN", "CENTRAL_WAREHOUSE"));
    }
}
