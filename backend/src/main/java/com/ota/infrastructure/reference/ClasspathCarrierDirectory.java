package com.ota.infrastructure.reference;

import com.ota.domain.CarrierDirectory;
import com.ota.domain.CarrierType;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * Carrier types read once from a classpath CSV (header {@code code,name,type}).
 *
 * <p>The file is validated at construction: every row needs exactly three fields, a carrier code of two or three
 * letters or digits, a non-blank name, a type of {@code BUDGET} or {@code FULL_SERVICE} and a code that appears only
 * once. A bad file fails fast with the file, line and value. Codes are trimmed and upper-cased.
 */
public final class ClasspathCarrierDirectory implements CarrierDirectory {

    private static final String HEADER = "code,name,type";
    private static final Pattern CODE = Pattern.compile("[A-Z0-9]{2,3}");

    private final Map<String, CarrierType> typeByCode;

    public ClasspathCarrierDirectory(String resourcePath) {
        this.typeByCode = Map.copyOf(load(resourcePath));
    }

    @Override
    public Optional<CarrierType> typeOf(String carrierCode) {
        return carrierCode == null ? Optional.empty() : Optional.ofNullable(typeByCode.get(normalise(carrierCode)));
    }

    private static Map<String, CarrierType> load(String resourcePath) {
        Map<String, CarrierType> result = new HashMap<>();
        ReferenceCsv.read("Carrier", resourcePath, HEADER).forEach(row -> addRow(row, result));
        return result;
    }

    private static void addRow(ReferenceCsv.Row row, Map<String, CarrierType> result) {
        row.requireFieldCount(3);
        String code = normalise(row.fields()[0]);
        if (!CODE.matcher(code).matches()) {
            throw row.fail("invalid carrier code '" + row.fields()[0] + "'");
        }
        if (row.fields()[1].isBlank()) {
            throw row.fail("blank carrier name for code '" + code + "'");
        }
        CarrierType type = parseType(row);
        if (result.putIfAbsent(code, type) != null) {
            throw row.fail("duplicate carrier code '" + code + "'");
        }
    }

    private static CarrierType parseType(ReferenceCsv.Row row) {
        String value = row.fields()[2];
        try {
            return CarrierType.valueOf(normalise(value));
        } catch (IllegalArgumentException e) {
            throw row.fail("invalid carrier type '" + value + "', expected BUDGET or FULL_SERVICE");
        }
    }

    private static String normalise(String value) {
        return value.strip().toUpperCase(Locale.ROOT);
    }
}
