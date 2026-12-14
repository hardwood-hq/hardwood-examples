/*
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Copyright The original authors
 *
 *  Licensed under the Apache Software License version 2.0, available at http://www.apache.org/licenses/LICENSE-2.0
 */
package dev.hardwood.examples.mapping;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

import dev.hardwood.InputFile;
import dev.hardwood.examples.mapping.Records.AddressBookEntry;
import dev.hardwood.examples.mapping.Records.Misfit;
import dev.hardwood.examples.mapping.Records.Person;
import dev.hardwood.examples.mapping.Records.Settings;
import dev.hardwood.reader.ParquetFileReader;
import dev.hardwood.reader.RowReader;
import dev.hardwood.row.StructAccessor;

/// Mapping Parquet rows onto Java records, three ways.
///
/// - [StaticMapper]: the schema is known when the code is written, so each field is read with
///   the typed accessor of its type.
/// - [PlanMapper]: the record type is known only at runtime. The mapper looks at the record class
///   and the file schema once, chooses one typed accessor per component, and then only calls them.
/// - [GenericMapper]: also for a record type known at runtime, but through `getValue`, deciding
///   everything per value.
///
/// Each bundled file is mapped with all three, and the records they produce are compared. Last, a
/// record type that does not fit its file shows [PlanMapper] refusing it before reading a row.
public final class Main {

    public static void main(String[] args) throws Exception {
        mapAll("Persons", Datasets.sample(Datasets.LOGICAL_TYPES), Person.class, StaticMapper::person);
        mapAll("Address book", Datasets.sample(Datasets.ADDRESS_BOOK), AddressBookEntry.class, StaticMapper::addressBookEntry);
        mapAll("Settings", Datasets.sample(Datasets.MAP_TYPES), Settings.class, StaticMapper::settings);
        refuseMisfit(Datasets.sample(Datasets.LOGICAL_TYPES));
    }

    /// A record whose component types do not fit the file is refused when the plan is built,
    /// before the first row is read.
    private static void refuseMisfit(InputFile file) throws Exception {
        System.out.println("=== A type that does not fit ===");
        try (ParquetFileReader reader = ParquetFileReader.open(file)) {
            PlanMapper.of(Misfit.class, reader.getFileSchema().getRootNode());
            throw new IllegalStateException("Misfit was not refused");
        }
        catch (IllegalArgumentException e) {
            System.out.println("  " + e.getMessage());
        }
    }

    /// Maps every row of `file` onto `type` with the three mappers, prints the records and fails if
    /// the mappers disagree on any of them.
    private static <T extends Record> void mapAll(String title, InputFile file, Class<T> type,
                                                  Function<StructAccessor, T> staticMapper) throws Exception {
        System.out.println("=== " + title + " ===");
        List<T> records = new ArrayList<>();
        try (ParquetFileReader reader = ParquetFileReader.open(file);
             RowReader rows = reader.rowReader()) {
            // Built once per file, before the first row: everything after this is calls.
            PlanMapper<T> planMapper = PlanMapper.of(type, reader.getFileSchema().getRootNode());

            while (rows.hasNext()) {
                rows.next();
                T fromStatic = staticMapper.apply(rows);
                T fromPlan = planMapper.map(rows);
                T fromGeneric = GenericMapper.map(type, rows);
                if (!fromStatic.equals(fromPlan) || !fromStatic.equals(fromGeneric)) {
                    throw new IllegalStateException("The mappers disagree:\n  static:  " + fromStatic
                            + "\n  plan:    " + fromPlan + "\n  generic: " + fromGeneric);
                }
                records.add(fromStatic);
            }
        }
        records.forEach(record -> System.out.println("  " + record));
        System.out.println("  All three mappers agree on " + records.size() + " rows.\n");
    }
}
