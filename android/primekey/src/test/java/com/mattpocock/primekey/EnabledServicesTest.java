package com.mattpocock.primekey;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class EnabledServicesTest {

    private static final String PKG = "com.mattpocock.primekey";
    private static final String CLS = "com.mattpocock.primekey.PrimeKeyService";

    @Test
    public void fullAndShortForms() {
        assertTrue(EnabledServices.contains("com.mattpocock.primekey/com.mattpocock.primekey.PrimeKeyService", PKG, CLS));
        assertTrue(EnabledServices.contains("com.mattpocock.primekey/.PrimeKeyService", PKG, CLS));
    }

    @Test
    public void amongOtherServices() {
        assertTrue(EnabledServices.contains(
                "flar2.homebutton/flar2.homebutton.a.a:com.mattpocock.primekey/.PrimeKeyService", PKG, CLS));
        assertTrue(EnabledServices.contains(
                "com.mattpocock.primekey/.PrimeKeyService:flar2.homebutton/flar2.homebutton.a.a", PKG, CLS));
    }

    @Test
    public void notEnabled() {
        assertFalse(EnabledServices.contains(null, PKG, CLS));
        assertFalse(EnabledServices.contains("", PKG, CLS));
        assertFalse(EnabledServices.contains("flar2.homebutton/flar2.homebutton.a.a", PKG, CLS));
        // 名稱相近但不同的元件不算
        assertFalse(EnabledServices.contains("com.mattpocock.primekey/.PrimeKeyServiceOld", PKG, CLS));
        assertFalse(EnabledServices.contains("com.mattpocock.primekey2/.PrimeKeyService", PKG, CLS));
    }
}
