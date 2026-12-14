/*
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Copyright The original authors
 *
 *  Licensed under the Apache Software License version 2.0, available at http://www.apache.org/licenses/LICENSE-2.0
 */
package dev.hardwood.examples.mapping;

import java.util.List;
import java.util.Locale;

import dev.hardwood.row.StructAccessor;
import dev.hardwood.schema.SchemaNode;

/// Matches a record component to a column: the column of the same name, or of its snake_case form.
final class Fields {

    private Fields() {
    }

    /// The index of the field `component` reads among `fields`: the field of the same name, or of
    /// its snake_case form.
    ///
    /// @throws IllegalArgumentException if there is no such field
    static int indexOf(List<SchemaNode> fields, String component) {
        for (int i = 0; i < fields.size(); i++) {
            if (reads(component, fields.get(i).name())) {
                return i;
            }
        }
        throw new IllegalArgumentException("No column for component '" + component + "'");
    }

    /// The index of the field `component` reads among the fields of `row`, by their names.
    ///
    /// @throws IllegalArgumentException if there is no such field
    static int indexOf(StructAccessor row, String component) {
        for (int i = 0; i < row.getFieldCount(); i++) {
            if (reads(component, row.getFieldName(i))) {
                return i;
            }
        }
        throw new IllegalArgumentException("No column for component '" + component + "'");
    }

    private static boolean reads(String component, String column) {
        return column.equals(component) || column.equals(snakeCase(component));
    }

    private static String snakeCase(String camelCase) {
        return camelCase.replaceAll("([a-z0-9])([A-Z])", "$1_$2").toLowerCase(Locale.ROOT);
    }
}
