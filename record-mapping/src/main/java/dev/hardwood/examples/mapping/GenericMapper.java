/*
 *  SPDX-License-Identifier: Apache-2.0
 *
 *  Copyright The original authors
 *
 *  Licensed under the Apache Software License version 2.0, available at http://www.apache.org/licenses/LICENSE-2.0
 */
package dev.hardwood.examples.mapping;

import java.lang.invoke.MethodType;
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.RecordComponent;
import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import dev.hardwood.row.PqList;
import dev.hardwood.row.PqMap;
import dev.hardwood.row.PqStruct;
import dev.hardwood.row.StructAccessor;

/// Maps rows onto a record type with the generic accessor `getValue`, deciding everything per row.
///
/// `getValue` returns each value decoded to the Java type of its annotation, boxed: an `Integer`,
/// a `LocalDate`, a `BigDecimal`, a nested struct as a `PqStruct`, a list as a `PqList`, a map as
/// a `PqMap`. This mapper needs no plan: it repeats for every row what [PlanMapper] decides once,
/// looking up each field by name, the record's constructor and each value's class. It takes the
/// value `getValue` gives, so it checks no more than that the value's class fits the component.
final class GenericMapper {

    private GenericMapper() {
    }

    static <T extends Record> T map(Class<T> type, StructAccessor row) {
        RecordComponent[] components = type.getRecordComponents();
        Class<?>[] parameterTypes = new Class<?>[components.length];
        Object[] values = new Object[components.length];
        for (int i = 0; i < components.length; i++) {
            RecordComponent component = components[i];
            parameterTypes[i] = component.getType();
            Object value = row.getValue(Fields.indexOf(row, component.getName()));
            values[i] = convert(value, component.getGenericType(), type.getSimpleName() + "." + component.getName());
        }
        try {
            return type.getDeclaredConstructor(parameterTypes).newInstance(values);
        }
        catch (ReflectiveOperationException e) {
            throw new IllegalStateException("Cannot construct " + type, e);
        }
    }

    /// `value`, as `getValue` returned it, as a value of `type`.
    private static Object convert(Object value, Type type, String component) {
        if (value == null) {
            if (type instanceof Class<?> c && c.isPrimitive()) {
                throw new IllegalArgumentException("Component '" + component + "' is a " + c + ", but the value is null");
            }
            return null;
        }
        if (type instanceof Class<?> c && c.isRecord() && value instanceof PqStruct struct) {
            return map(c.asSubclass(Record.class), struct);
        }
        if (type instanceof ParameterizedType p && p.getRawType() == List.class && value instanceof PqList list) {
            List<Object> elements = new ArrayList<>(list.size());
            for (Object element : list.values()) {
                elements.add(convert(element, p.getActualTypeArguments()[0], component));
            }
            return elements;
        }
        if (type instanceof ParameterizedType p && p.getRawType() == Map.class && value instanceof PqMap map) {
            Map<Object, Object> entries = new LinkedHashMap<>();
            for (PqMap.Entry entry : map.getEntries()) {
                entries.put(convert(entry.getKey(), p.getActualTypeArguments()[0], component),
                        convert(entry.getValue(), p.getActualTypeArguments()[1], component));
            }
            return entries;
        }
        if (type instanceof Class<?> c) {
            Class<?> boxed = boxed(c);
            if (boxed.isInstance(value)) {
                return value;
            }
            // getValue gives an INT(8) or INT(16) column's value as a Byte or a Short
            if (boxed == Integer.class && (value instanceof Byte || value instanceof Short)) {
                return ((Number) value).intValue();
            }
        }
        throw new IllegalArgumentException("Component '" + component + "' (" + type.getTypeName()
                + ") cannot hold the value " + value + " (" + value.getClass().getSimpleName() + ")");
    }

    /// `type`'s box for a primitive type, `type` itself otherwise.
    private static Class<?> boxed(Class<?> type) {
        return MethodType.methodType(type).wrap().returnType();
    }
}
