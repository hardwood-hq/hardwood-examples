/*
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Copyright The original authors
 *
 *  Licensed under the Apache Software License version 2.0, available at http://www.apache.org/licenses/LICENSE-2.0
 */
package dev.hardwood.examples.mapping;

import java.lang.reflect.Constructor;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

import dev.hardwood.metadata.LogicalType;
import dev.hardwood.metadata.PhysicalType;
import dev.hardwood.metadata.RepetitionType;
import dev.hardwood.row.PqList;
import dev.hardwood.row.PqMap;
import dev.hardwood.row.PqStruct;
import dev.hardwood.row.StructAccessor;
import dev.hardwood.schema.SchemaNode;

/// Maps rows onto a record type the code learns only at runtime.
///
/// [#of] looks at the record class and the file schema once and builds one reader per record
/// component, each calling the typed accessor of the component's type. Mapping a row then only
/// calls those readers: nothing is looked up or decided per row. A component whose column does not
/// hold values of its type is refused when the mapper is built, not when the first row arrives.
///
/// The mapper reads the component types this example's records use; another type is one more
/// entry in [#LEAVES], [#KEYS] or [#VALUES] and one more case in [#holds].
final class PlanMapper<T extends Record> {

    /// Reads field `index` of a row or a struct as one record component.
    private interface FieldReader {
        Object read(StructAccessor row, int index);
    }

    /// The typed accessor of each leaf component type. A primitive column read into a boxed
    /// component is tested for null first, as `getInt` and `getLong` return primitives.
    private static final Map<Class<?>, FieldReader> LEAVES = Map.of(
            int.class, StructAccessor::getInt,
            Integer.class, (row, index) -> row.isNull(index) ? null : row.getInt(index),
            long.class, StructAccessor::getLong,
            Long.class, (row, index) -> row.isNull(index) ? null : row.getLong(index),
            String.class, StructAccessor::getString,
            LocalDate.class, StructAccessor::getDate,
            LocalTime.class, StructAccessor::getTime,
            Instant.class, StructAccessor::getTimestamp,
            BigDecimal.class, StructAccessor::getDecimal,
            UUID.class, StructAccessor::getUuid);

    /// The typed getter of each map key type.
    private static final Map<Class<?>, Function<PqMap.Entry, Object>> KEYS = Map.of(
            String.class, PqMap.Entry::getStringKey,
            Integer.class, PqMap.Entry::getIntKey);

    /// The typed getter of each map value type.
    private static final Map<Class<?>, Function<PqMap.Entry, Object>> VALUES = Map.of(
            String.class, PqMap.Entry::getStringValue,
            Long.class, entry -> entry.isValueNull() ? null : entry.getLongValue());

    private final Constructor<T> constructor;
    private final int[] fields;
    private final FieldReader[] readers;

    private PlanMapper(Constructor<T> constructor, int[] fields, FieldReader[] readers) {
        this.constructor = constructor;
        this.fields = fields;
        this.readers = readers;
    }

    /// A mapper of `group`'s fields (the file schema's root node, or a struct) onto `type`.
    ///
    /// @throws IllegalArgumentException if a component has no column, or one it cannot be read from
    static <T extends Record> PlanMapper<T> of(Class<T> type, SchemaNode.GroupNode group) {
        RecordComponent[] components = type.getRecordComponents();
        Class<?>[] parameterTypes = new Class<?>[components.length];
        int[] fields = new int[components.length];
        FieldReader[] readers = new FieldReader[components.length];
        for (int i = 0; i < components.length; i++) {
            RecordComponent component = components[i];
            parameterTypes[i] = component.getType();
            fields[i] = Fields.indexOf(group.children(), component.getName());
            String name = type.getSimpleName() + "." + component.getName();
            readers[i] = reader(component.getGenericType(), group.children().get(fields[i]), name);
        }
        try {
            return new PlanMapper<>(type.getDeclaredConstructor(parameterTypes), fields, readers);
        }
        catch (NoSuchMethodException e) {
            throw new IllegalArgumentException(type + " has no canonical constructor", e);
        }
    }

    /// The record the current row, or a struct of it, holds.
    T map(StructAccessor row) {
        Object[] values = new Object[readers.length];
        for (int i = 0; i < readers.length; i++) {
            values[i] = readers[i].read(row, fields[i]);
        }
        try {
            return constructor.newInstance(values);
        }
        catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot construct " + constructor.getDeclaringClass(), e);
        }
    }

    // ==================== Choosing a reader, once per component ====================

    /// The reader of `field` as a component of type `type`, chosen by the field's shape.
    private static FieldReader reader(Type type, SchemaNode field, String component) {
        boolean repeated = field.repetitionType() == RepetitionType.REPEATED;
        if (type instanceof ParameterizedType p && p.getRawType() == List.class) {
            // A repeated field without a LIST annotation reads as a list whose element is the field
            SchemaNode element = repeated ? field : listElement(field, component);
            Function<PqList, List<?>> elements = listReader(p.getActualTypeArguments()[0], element, component);
            return (row, index) -> {
                PqList value = row.getList(index);
                return value == null ? null : elements.apply(value);
            };
        }
        if (repeated) {
            throw new IllegalArgumentException("Component '" + component + "' reads column '" + field.name()
                    + "', which is repeated and reads as a list");
        }
        if (type instanceof Class<?> c && c.isRecord()) {
            PlanMapper<?> struct = of(c.asSubclass(Record.class), struct(field, component));
            return (row, index) -> {
                PqStruct value = row.getStruct(index);
                return value == null ? null : struct.map(value);
            };
        }
        if (type instanceof ParameterizedType p && p.getRawType() == Map.class) {
            return mapReader(p, field, component);
        }
        if (type instanceof Class<?> c && LEAVES.containsKey(c)) {
            SchemaNode.PrimitiveNode leaf = leaf(field, component, c);
            if (c.isPrimitive() && leaf.repetitionType() == RepetitionType.OPTIONAL) {
                throw mismatch(component, c, leaf, "an optional column needs a boxed type");
            }
            return LEAVES.get(c);
        }
        throw unsupported(component, type);
    }

    /// The reader of a list's elements, through the list's typed view of the element type.
    private static Function<PqList, List<?>> listReader(Type type, SchemaNode element, String component) {
        if (type instanceof Class<?> c && c.isRecord()) {
            PlanMapper<?> struct = of(c.asSubclass(Record.class), struct(element, component));
            return list -> {
                List<Object> values = new ArrayList<>(list.size());
                for (PqStruct value : list.structs()) {
                    values.add(value == null ? null : struct.map(value));
                }
                return values;
            };
        }
        if (type == String.class) {
            leaf(element, component, String.class);
            return list -> new ArrayList<>(list.strings());
        }
        throw unsupported(component, type);
    }

    private static FieldReader mapReader(ParameterizedType type, SchemaNode field, String component) {
        if (!(field instanceof SchemaNode.GroupNode map && map.isMap())) {
            throw new IllegalArgumentException("Component '" + component + "' reads column '" + field.name()
                    + "', which is not a map");
        }
        if (map.getMapValue() == null) {
            throw new IllegalArgumentException("Component '" + component + "' reads map column '" + field.name()
                    + "', which has keys only");
        }
        Function<PqMap.Entry, Object> keys = entryReader(KEYS, type.getActualTypeArguments()[0], map.getMapKey(), component);
        Function<PqMap.Entry, Object> values = entryReader(VALUES, type.getActualTypeArguments()[1], map.getMapValue(), component);
        return (row, index) -> {
            PqMap value = row.getMap(index);
            if (value == null) {
                return null;
            }
            Map<Object, Object> entries = new LinkedHashMap<>();
            for (PqMap.Entry entry : value.getEntries()) {
                entries.put(keys.apply(entry), values.apply(entry));
            }
            return entries;
        };
    }

    private static Function<PqMap.Entry, Object> entryReader(Map<Class<?>, Function<PqMap.Entry, Object>> getters,
                                                             Type type, SchemaNode column, String component) {
        if (type instanceof Class<?> c && getters.containsKey(c)) {
            leaf(column, component, c);
            return getters.get(c);
        }
        throw unsupported(component, type);
    }

    // ==================== Checks ====================

    /// Whether `leaf` holds values of `type`, as its physical type and annotation say: the
    /// columns the typed accessor of `type` reads without loss.
    private static boolean holds(Class<?> type, SchemaNode.PrimitiveNode leaf) {
        LogicalType annotation = leaf.logicalType();
        PhysicalType physical = leaf.type();
        if (type == int.class || type == Integer.class) {
            // an unsigned INT(32) holds values an int cannot
            return physical == PhysicalType.INT32 && (annotation == null
                    || annotation instanceof LogicalType.IntType t && (t.isSigned() || t.bitWidth() < 32));
        }
        if (type == long.class || type == Long.class) {
            return physical == PhysicalType.INT64 && (annotation == null
                    || annotation instanceof LogicalType.IntType t && t.isSigned());
        }
        if (type == String.class) {
            return physical == PhysicalType.BYTE_ARRAY
                    && (annotation instanceof LogicalType.StringType || annotation instanceof LogicalType.JsonType);
        }
        if (type == Instant.class) {
            return annotation instanceof LogicalType.TimestampType t ? t.isAdjustedToUTC()
                    : annotation == null && physical == PhysicalType.INT96;
        }
        return type == LocalDate.class && annotation instanceof LogicalType.DateType
                || type == LocalTime.class && annotation instanceof LogicalType.TimeType
                || type == BigDecimal.class && annotation instanceof LogicalType.DecimalType
                || type == UUID.class && annotation instanceof LogicalType.UuidType;
    }

    /// `field` as a leaf that holds values of `type`.
    private static SchemaNode.PrimitiveNode leaf(SchemaNode field, String component, Class<?> type) {
        if (!(field instanceof SchemaNode.PrimitiveNode leaf)) {
            throw new IllegalArgumentException("Component '" + component + "' reads column '" + field.name()
                    + "', which is a group");
        }
        if (!holds(type, leaf)) {
            throw mismatch(component, type, leaf, "which " + type.getSimpleName() + " cannot hold");
        }
        return leaf;
    }

    private static SchemaNode.GroupNode struct(SchemaNode field, String component) {
        if (field instanceof SchemaNode.GroupNode group && group.isStruct()) {
            return group;
        }
        throw new IllegalArgumentException("Component '" + component + "' reads column '" + field.name()
                + "', which is not a struct");
    }

    private static SchemaNode listElement(SchemaNode field, String component) {
        if (field instanceof SchemaNode.GroupNode group && group.isList() && group.getListElement() != null) {
            return group.getListElement();
        }
        throw new IllegalArgumentException("Component '" + component + "' reads column '" + field.name()
                + "', which is not a list");
    }

    private static IllegalArgumentException mismatch(String component, Class<?> type, SchemaNode.PrimitiveNode leaf,
                                                     String why) {
        return new IllegalArgumentException("Component '" + component + "' (" + type.getSimpleName() + ") reads column '"
                + leaf.name() + "' (" + leaf.type() + (leaf.logicalType() == null ? "" : " annotated " + leaf.logicalType())
                + "), " + why);
    }

    private static IllegalArgumentException unsupported(String component, Type type) {
        return new IllegalArgumentException("Component '" + component + "' has type " + type.getTypeName()
                + ", which this mapper does not read");
    }
}
