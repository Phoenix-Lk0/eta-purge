package io.github.etapurge.hook;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.List;


/** 不依赖目标类名的反射工具，用于处理 Eta 混淆后的类与方法。 */
public final class Reflect {
    private Reflect() {}

    /** 尝试写字段（setAccessible 后 Field.set；对普通数据类 final 实例字段可用）。 */
    public static boolean setField(Object target, Field field, Object value) {
        if (target == null || field == null) return false;
        try {
            field.setAccessible(true);
            field.set(target, value);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    public static Class<?> typeFromDescriptor(String desc, ClassLoader cl) throws ClassNotFoundException {
        switch (desc) {
            case "V": return void.class;
            case "Z": return boolean.class;
            case "B": return byte.class;
            case "S": return short.class;
            case "C": return char.class;
            case "I": return int.class;
            case "J": return long.class;
            case "F": return float.class;
            case "D": return double.class;
        }
        if (desc.startsWith("L") && desc.endsWith(";")) {
            return Class.forName(desc.substring(1, desc.length() - 1).replace('/', '.'), false, cl);
        }
        if (desc.startsWith("[")) {
            return Class.forName(desc.replace('/', '.'), false, cl);
        }
        throw new ClassNotFoundException("bad descriptor: " + desc);
    }

    /** 解析 DexKit 的 "Lpkg/Cls;->name(desc)ret" 形式。 */
    public static Method methodFromDescriptor(String descriptor, ClassLoader cl) throws Exception {
        int arrow = descriptor.indexOf("->");
        if (arrow <= 0) throw new IllegalArgumentException("bad method descriptor: " + descriptor);
        Class<?> cls = typeFromDescriptor(descriptor.substring(0, arrow), cl);
        String rest = descriptor.substring(arrow + 2);
        int lp = rest.indexOf('(');
        int rp = rest.indexOf(')', lp + 1);
        String name = rest.substring(0, lp);
        String params = rest.substring(lp + 1, rp).replace(" ", "");
        List<Class<?>> types = new ArrayList<>();
        int i = 0;
        while (i < params.length()) {
            int start = i;
            while (params.charAt(i) == '[') i++;
            if (params.charAt(i) == 'L') {
                i = params.indexOf(';', i) + 1;
            } else {
                i++;
            }
            types.add(typeFromDescriptor(params.substring(start, i), cl));
        }
        return cls.getDeclaredMethod(name, types.toArray(new Class<?>[0]));
    }

    public static String descriptorOf(Class<?> type) {
        if (type.isPrimitive()) {
            if (type == void.class) return "V";
            if (type == boolean.class) return "Z";
            if (type == byte.class) return "B";
            if (type == short.class) return "S";
            if (type == char.class) return "C";
            if (type == int.class) return "I";
            if (type == long.class) return "J";
            if (type == float.class) return "F";
            if (type == double.class) return "D";
        }
        if (type.isArray()) return "[" + descriptorOf(type.getComponentType());
        return "L" + type.getName().replace('.', '/') + ";";
    }

    public static String methodKey(Method m) {
        StringBuilder sb = new StringBuilder();
        sb.append(descriptorOf(m.getDeclaringClass())).append("->").append(m.getName()).append('(');
        for (Class<?> p : m.getParameterTypes()) sb.append(descriptorOf(p));
        sb.append(')').append(descriptorOf(m.getReturnType()));
        return sb.toString();
    }

    public static List<Field> allFields(Class<?> cls) {
        List<Field> out = new ArrayList<>();
        Class<?> cur = cls;
        while (cur != null && cur != Object.class) {
            for (Field f : cur.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers())) continue;
                try {
                    f.setAccessible(true);
                } catch (Throwable ignored) {
                }
                out.add(f);
            }
            cur = cur.getSuperclass();
        }
        return out;
    }

    public static List<Object> fieldValues(Object target) {
        List<Object> out = new ArrayList<>();
        if (target == null) return out;
        for (Field f : allFields(target.getClass())) {
            try {
                out.add(f.get(target));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static Field fieldOfType(Class<?> cls, Class<?> type) {
        for (Field f : allFields(cls)) {
            if (f.getType() == type) return f;
        }
        return null;
    }

    /** 返回对象中某个字符串字段的最长值（用于消息正文）。 */
    public static String longestString(Object target) {
        if (target == null) return null;
        String best = null;
        for (Field f : allFields(target.getClass())) {
            if (f.getType() != String.class) continue;
            try {
                String v = (String) f.get(target);
                if (v == null) continue;
                if (best == null || v.length() > best.length()) best = v;
            } catch (Throwable ignored) {
            }
        }
        return best;
    }

    /** 对象中所有字符串字段（按声明顺序）。 */
    public static List<String> allStrings(Object target) {
        List<String> out = new ArrayList<>();
        if (target == null) return out;
        for (Field f : allFields(target.getClass())) {
            if (f.getType() != String.class) continue;
            try {
                out.add((String) f.get(target));
            } catch (Throwable ignored) {
            }
        }
        return out;
    }

    public static int countFieldsOfType(Class<?> cls, Class<?> type) {
        int n = 0;
        for (Field f : allFields(cls)) {
            if (f.getType() == type) n++;
        }
        return n;
    }

    public static int countNonStringFields(Object target) {
        int n = 0;
        for (Field f : allFields(target.getClass())) {
            if (f.getType() != String.class) n++;
        }
        return n;
    }

    public static Constructor<?> constructorWithParams(Class<?> cls, Class<?>... types) {
        for (Constructor<?> c : cls.getDeclaredConstructors()) {
            Class<?>[] ps = c.getParameterTypes();
            if (ps.length != types.length) continue;
            boolean ok = true;
            for (int i = 0; i < ps.length; i++) {
                if (types[i] != null && ps[i] != types[i]) {
                    ok = false;
                    break;
                }
            }
            if (ok) {
                try {
                    c.setAccessible(true);
                } catch (Throwable ignored) {
                }
                return c;
            }
        }
        return null;
    }

    public static Object construct(Constructor<?> c, Object... args) throws Exception {
        c.setAccessible(true);
        return c.newInstance(args);
    }

    public static Object invoke(Method m, Object target, Object... args) throws Exception {
        m.setAccessible(true);
        return m.invoke(target, args);
    }

    public static Object getFieldValue(Field f, Object target) {
        try {
            f.setAccessible(true);
            return f.get(target);
        } catch (Throwable t) {
            return null;
        }
    }

    public static boolean isEnumConstant(Object value, int ordinal) {
        return value instanceof Enum && ((Enum<?>) value).ordinal() == ordinal;
    }
}
