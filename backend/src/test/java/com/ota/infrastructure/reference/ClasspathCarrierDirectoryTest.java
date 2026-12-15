package com.ota.infrastructure.reference;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.ota.domain.CarrierType;
import java.util.List;
import org.junit.jupiter.api.Test;

class ClasspathCarrierDirectoryTest {

    private static final String SHIPPED = "reference/carriers.csv";
    private static final String FIXTURES = "reference/carrier-fixtures/";

    @Test
    void shippedFileMapsBudgetCarriers() {
        ClasspathCarrierDirectory directory = new ClasspathCarrierDirectory(SHIPPED);

        assertThat(List.of("FR", "U2", "VY"))
                .allSatisfy(code -> assertThat(directory.typeOf(code)).contains(CarrierType.BUDGET));
    }

    @Test
    void shippedFileMapsFullServiceCarriers() {
        ClasspathCarrierDirectory directory = new ClasspathCarrierDirectory(SHIPPED);

        assertThat(List.of("IB", "BA", "LH", "AF", "KL"))
                .allSatisfy(code -> assertThat(directory.typeOf(code)).contains(CarrierType.FULL_SERVICE));
    }

    @Test
    void unknownCodeGivesEmptyResult() {
        assertThat(new ClasspathCarrierDirectory(SHIPPED).typeOf("ZZ")).isEmpty();
    }

    @Test
    void lowerCaseCodeWithWhitespaceIsNormalisedInFileAndLookup() {
        ClasspathCarrierDirectory directory = new ClasspathCarrierDirectory(FIXTURES + "normalised.csv");

        assertThat(directory.typeOf("FR")).contains(CarrierType.BUDGET);
        assertThat(directory.typeOf(" ib ")).contains(CarrierType.FULL_SERVICE);
    }

    @Test
    void malformedRowFailsWithFileLineAndValue() {
        assertThatThrownBy(() -> new ClasspathCarrierDirectory(FIXTURES + "malformed-row.csv"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("malformed-row.csv")
                .hasMessageContaining("line 3")
                .hasMessageContaining("IB,Iberia");
    }

    @Test
    void duplicateCodeFailsWithFileLineAndValue() {
        assertThatThrownBy(() -> new ClasspathCarrierDirectory(FIXTURES + "duplicate.csv"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("duplicate.csv")
                .hasMessageContaining("line 3")
                .hasMessageContaining("FR");
    }

    @Test
    void invalidTypeFailsWithFileLineAndValue() {
        assertThatThrownBy(() -> new ClasspathCarrierDirectory(FIXTURES + "invalid-type.csv"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("invalid-type.csv")
                .hasMessageContaining("line 2")
                .hasMessageContaining("LOWCOST");
    }

    @Test
    void blankNameFailsWithFileAndLine() {
        assertThatThrownBy(() -> new ClasspathCarrierDirectory(FIXTURES + "blank-name.csv"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("blank-name.csv")
                .hasMessageContaining("line 2");
    }

    @Test
    void badCodeFailsWithFileLineAndValue() {
        assertThatThrownBy(() -> new ClasspathCarrierDirectory(FIXTURES + "bad-code.csv"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("bad-code.csv")
                .hasMessageContaining("line 2")
                .hasMessageContaining("F-R");
    }

    @Test
    void missingFileFailsNamingTheResource() {
        assertThatThrownBy(() -> new ClasspathCarrierDirectory(FIXTURES + "does-not-exist.csv"))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("does-not-exist.csv");
    }
}
