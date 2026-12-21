package io.github.etapurge.hook;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/** 对 Eta 消息 / 请求 / 响应对象的反射操作（适配混淆后的字段与方法名）。 */
public final class MsgUtil {
    private MsgUtil() {}

    private static volatile Class<?> systemClass;

    public static void setSystemClass(Class<?> c) {
        systemClass = c;
    }

    public static Class<?> systemClass() {
        return systemClass;
    }

    /** 从消息列表中识别 AgentMessage.System 类（String,String,boolean 三字段）。 */
    public static void ensureSystemClass(List<Object> messages) {
        if (systemClass != null || messages == null) return;
        for (Object m : messages) {
            if (m == null) continue;
            List<Field> fs = Reflect.allFields(m.getClass());
            int strings = 0, bools = 0;
            for (Field f : fs) {
                if (f.getType() == String.class) strings++;
                else if (f.getType() == boolean.class) bools++;
                else { strings = -1; break; }
            }
            if (strings == 2 && bools == 1) {
                systemClass = m.getClass();
                return;
            }
        }
    }

    public static boolean hasCharacterPersona(List<Object> messages) {
        if (messages == null) return false;
        for (Object m : messages) {
            if (!isSystemMessage(m)) continue;
            for (Field f : Reflect.allFields(m.getClass())) {
                if (f.getType() == boolean.class) {
                    Object v = Reflect.getFieldValue(f, m);
                    if (v instanceof Boolean && (Boolean) v) return true;
                }
            }
        }
        return false;
    }

    public static int purposeOrdinal(Object request) {
        if (request == null) return -1;
        for (Field f : Reflect.allFields(request.getClass())) {
            if (!f.getType().isEnum()) continue;
            Object[] constants = f.getType().getEnumConstants();
            if (constants == null || constants.length != 5) continue;
            Object v = Reflect.getFieldValue(f, request);
            if (v instanceof Enum) return ((Enum<?>) v).ordinal();
        }
        return -1;
    }

    public static boolean isSystemMessage(Object o) {
        Class<?> sc = systemClass;
        return o != null && sc != null && o.getClass() == sc;
    }

    /** 用 (String,String,boolean) 构造器创建系统消息。 */
    public static Object buildSystem(String content) {
        Class<?> sc = systemClass;
        if (sc == null) return null;
        try {
            Constructor<?> ctor = null;
            for (Constructor<?> c : sc.getDeclaredConstructors()) {
                Class<?>[] p = c.getParameterTypes();
                if (p.length == 3 && p[0] == String.class && p[1] == String.class && p[2] == boolean.class) {
                    ctor = c;
                    break;
                }
            }
            if (ctor == null) return null;
            return Reflect.construct(ctor, content, "", false);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 复制一条系统消息并替换正文。 */
    public static Object rebuildSystem(Object template, String content) {
        if (template == null) return null;
        try {
            Class<?> cls = template.getClass();
            String oldContent = Reflect.longestString(template);
            String messageId = "";
            for (Field f : Reflect.allFields(cls)) {
                if (f.getType() != String.class) continue;
                String v = (String) Reflect.getFieldValue(f, template);
                if (v != null && !v.equals(oldContent)) {
                    messageId = v;
                    break;
                }
            }
            boolean flag = false;
            for (Field f : Reflect.allFields(cls)) {
                if (f.getType() == boolean.class) {
                    Object v = Reflect.getFieldValue(f, template);
                    if (v instanceof Boolean) flag = (Boolean) v;
                    break;
                }
            }
            Constructor<?> ctor = null;
            for (Constructor<?> c : cls.getDeclaredConstructors()) {
                Class<?>[] p = c.getParameterTypes();
                if (p.length == 3 && p[0] == String.class && p[1] == String.class && p[2] == boolean.class) {
                    ctor = c;
                    break;
                }
            }
            if (ctor == null) return null;
            return Reflect.construct(ctor, content, messageId, flag);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 返回列表的同类可写集合（Kotlin ListBuilder 等具体类型必须按原类型构造）。 */
    public static Object buildCollectionLike(Class<?> returnType, List<Object> items) {
        if (returnType == null) return new ArrayList<>(items);
        try {
            if (!returnType.isInterface()
                    && returnType != ArrayList.class
                    && !java.lang.reflect.Modifier.isAbstract(returnType.getModifiers())) {
                // ListBuilder(int capacity)
                try {
                    Constructor<?> c = returnType.getDeclaredConstructor(int.class);
                    c.setAccessible(true);
                    Object list = c.newInstance(items.size());
                    Method addAll = findAddAll(returnType);
                    if (addAll != null) {
                        addAll.setAccessible(true);
                        addAll.invoke(list, items);
                        return list;
                    }
                } catch (Throwable ignored) {
                }
                try {
                    Constructor<?> c = returnType.getDeclaredConstructor();
                    c.setAccessible(true);
                    Object list = c.newInstance();
                    Method addAll = findAddAll(returnType);
                    if (addAll != null) {
                        addAll.setAccessible(true);
                        addAll.invoke(list, items);
                        return list;
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        if (returnType == null || returnType.isAssignableFrom(ArrayList.class)) {
            return new ArrayList<>(items);
        }
        return null;
    }

    private static Method findAddAll(Class<?> cls) {
        for (Method m : cls.getMethods()) {
            if (m.getName().equals("addAll") && m.getParameterCount() == 1
                    && m.getParameterTypes()[0] == java.util.Collection.class) {
                return m;
            }
        }
        return null;
    }

    // ---------------- 请求 ----------------

    public static List<Object> listFieldValue(Object request, boolean messages) {
        List<Field> lists = new ArrayList<>();
        for (Field f : Reflect.allFields(request.getClass())) {
            if (List.class.isAssignableFrom(f.getType())) lists.add(f);
        }
        if (lists.size() < 2) return null;
        Object first = Reflect.getFieldValue(lists.get(0), request);
        Object second = Reflect.getFieldValue(lists.get(1), request);
        List<?> a = first instanceof List ? (List<?>) first : null;
        List<?> b = second instanceof List ? (List<?>) second : null;
        List<?> msgList = pickMessagesList(a, b);
        return toObjectList(msgList);
    }

    private static List<?> pickMessagesList(List<?> a, List<?> b) {
        Class<?> sc = systemClass;
        if (sc != null) {
            if (containsClass(a, sc)) return a;
            if (containsClass(b, sc)) return b;
        }
        if (looksLikeMessages(a) && !looksLikeMessages(b)) return a;
        if (looksLikeMessages(b) && !looksLikeMessages(a)) return b;
        return a != null ? a : b;
    }

    private static boolean containsClass(List<?> list, Class<?> cls) {
        if (list == null) return false;
        for (Object o : list) {
            if (o != null && o.getClass() == cls) return true;
        }
        return false;
    }

    private static boolean looksLikeMessages(List<?> list) {
        if (list == null) return false;
        int heterogeneous = 0;
        Class<?> first = null;
        for (Object o : list) {
            if (o == null) continue;
            if (first == null) first = o.getClass();
            else if (o.getClass() != first) heterogeneous++;
        }
        return heterogeneous > 0;
    }

    private static List<Object> toObjectList(List<?> list) {
        if (list == null) return null;
        List<Object> out = new ArrayList<>(list.size());
        out.addAll(list);
        return out;
    }

    public static boolean isChatRequest(Object request) {
        if (request == null) return false;
        for (Field f : Reflect.allFields(request.getClass())) {
            if (!f.getType().isEnum()) continue;
            Object v = Reflect.getFieldValue(f, request);
            if (v instanceof Enum) {
                Object[] constants = f.getType().getEnumConstants();
                if (constants != null && constants.length == 5) {
                    return ((Enum<?>) v).ordinal() == 0;
                }
            }
        }
        return true;
    }

    /** 构造新的 ProviderRequest，替换 messages。 */
    public static Object requestWithMessages(Object request, List<Object> newMessages) {
        try {
            Class<?> cls = request.getClass();
            List<Field> listFields = new ArrayList<>();
            Object config = null, tools = null, session = null, purpose = null, images = null;
            List<?> oldMessages = null;
            for (Field f : Reflect.allFields(cls)) {
                Object v = Reflect.getFieldValue(f, request);
                if (List.class.isAssignableFrom(f.getType())) {
                    listFields.add(f);
                } else if (f.getType() == String.class) {
                    session = v;
                } else if (f.getType().isEnum()) {
                    purpose = v;
                } else if (java.util.Map.class.isAssignableFrom(f.getType())) {
                    images = v;
                } else if (v != null) {
                    config = v;
                }
            }
            if (listFields.size() < 2) return null;
            Object l0 = Reflect.getFieldValue(listFields.get(0), request);
            Object l1 = Reflect.getFieldValue(listFields.get(1), request);
            List<?> a = l0 instanceof List ? (List<?>) l0 : null;
            List<?> b = l1 instanceof List ? (List<?>) l1 : null;
            oldMessages = pickMessagesList(a, b);
            tools = (oldMessages == a) ? b : a;

            Constructor<?> ctor = null;
            for (Constructor<?> c : cls.getDeclaredConstructors()) {
                Class<?>[] p = c.getParameterTypes();
                if (p.length == 6 && List.class.isAssignableFrom(p[1])
                        && List.class.isAssignableFrom(p[2]) && p[3] == String.class
                        && java.util.Map.class.isAssignableFrom(p[5])) {
                    ctor = c;
                    break;
                }
            }
            if (ctor == null) return null;
            // 固定按 Kotlin 数据类主构造顺序：config, messages, tools, sessionId, purpose, toolResultImages
            Object result = Reflect.construct(ctor, config, newMessages, tools, session, purpose, images);
            return result;
        } catch (Throwable t) {
            HookRuntime.log(android.util.Log.WARN, "requestWithMessages failed", t);
            return null;
        }
    }

    // ---------------- 响应 ----------------

    /** 从 AgentModelRetry.Result 递归寻找 Assistant 消息对象（含 blocks:List 与 stopReason:enum）。 */
    public static Object findAssistant(Object obj, int depth) {
        if (obj == null || depth > 4) return null;
        Class<?> c = obj.getClass();
        boolean hasList = false, hasEnum = false;
        for (Field f : Reflect.allFields(c)) {
            if (List.class.isAssignableFrom(f.getType())) hasList = true;
            if (f.getType().isEnum()) hasEnum = true;
        }
        if (hasList && hasEnum) return obj;
        for (Field f : Reflect.allFields(c)) {
            Object v = Reflect.getFieldValue(f, obj);
            if (v == null || v instanceof CharSequence || v instanceof Number
                    || v instanceof Boolean || v instanceof Enum) continue;
            Object found = findAssistant(v, depth + 1);
            if (found != null) return found;
        }
        return null;
    }

    public static List<?> blocksOf(Object assistant) {
        for (Field f : Reflect.allFields(assistant.getClass())) {
            if (List.class.isAssignableFrom(f.getType())) {
                Object v = Reflect.getFieldValue(f, assistant);
                if (v instanceof List) return (List<?>) v;
            }
        }
        return null;
    }

    public static int stopOrdinal(Object assistant) {
        for (Field f : Reflect.allFields(assistant.getClass())) {
            if (!f.getType().isEnum()) continue;
            Object v = Reflect.getFieldValue(f, assistant);
            if (v instanceof Enum) return ((Enum<?>) v).ordinal();
        }
        return -1;
    }

    public static String assistantText(Object assistant) {
        List<?> blocks = blocksOf(assistant);
        if (blocks == null) return "";
        StringBuilder sb = new StringBuilder();
        for (Object block : blocks) {
            if (block == null) continue;
            List<Field> fields = Reflect.allFields(block.getClass());
            int strings = 0;
            int nonStrings = 0;
            for (Field f : fields) {
                if (f.getType() == String.class) strings++;
                else nonStrings++;
            }
            if (strings >= 1 && strings <= 2 && nonStrings == 0) {
                String t = Reflect.longestString(block);
                if (t != null) sb.append(t);
            }
        }
        return sb.toString();
    }

    public static boolean hasToolCalls(Object assistant) {
        List<?> blocks = blocksOf(assistant);
        if (blocks == null) return false;
        for (Object block : blocks) {
            if (block == null) continue;
            int strings = Reflect.countFieldsOfType(block.getClass(), String.class);
            if (strings >= 3) return true;
        }
        return false;
    }

    // ---------------- 构造用户消息 ----------------

    /** 从已有消息列表中找出 User 消息模板，并构造一条正文为 text 的 User 消息。 */
    public static Object buildUserMessage(List<Object> messages, String text) {
        if (messages == null) return null;
        try {
            for (Object msg : messages) {
                if (msg == null || isSystemMessage(msg)) continue;
                Class<?> cls = msg.getClass();
                List<Field> fields = Reflect.allFields(cls);
                boolean hasList = false;
                int booleans = 0;
                boolean hasEnum = false;
                for (Field f : fields) {
                    if (List.class.isAssignableFrom(f.getType())) hasList = true;
                    if (f.getType() == boolean.class) booleans++;
                    if (f.getType().isEnum()) hasEnum = true;
                }
                if (!hasList || !hasEnum || booleans < 2) continue;

                List<?> parts = null;
                Object origin = null;
                for (Field f : fields) {
                    if (List.class.isAssignableFrom(f.getType())) {
                        Object v = Reflect.getFieldValue(f, msg);
                        if (v instanceof List) parts = (List<?>) v;
                    }
                    if (f.getType().isEnum()) {
                        Object[] constants = f.getType().getEnumConstants();
                        // AgentUserTurnOrigin: PROMPT(0), STEERING, OBSERVATION, COMPACTION_PROMPT
                        if (constants != null && constants.length > 0) origin = constants[0];
                    }
                }
                if (parts == null || parts.isEmpty() || origin == null) continue;
                Object textPart = parts.get(0);
                if (textPart == null) continue;
                Class<?> partClass = textPart.getClass();
                if (Reflect.countFieldsOfType(partClass, String.class) != 1) continue;
                Constructor<?> partCtor = Reflect.constructorWithParams(partClass, String.class);
                if (partCtor == null) continue;
                Object newPart = Reflect.construct(partCtor, text);
                List<Object> newParts = new ArrayList<>();
                newParts.add(newPart);

                Constructor<?> userCtor = null;
                for (Constructor<?> c : cls.getDeclaredConstructors()) {
                    Class<?>[] p = c.getParameterTypes();
                    if (p.length != 6) continue;
                    int lists = 0, enums = 0, strings = 0, bools = 0;
                    for (Class<?> t : p) {
                        if (t == List.class) lists++;
                        else if (t.isEnum()) enums++;
                        else if (t == String.class) strings++;
                        else if (t == boolean.class) bools++;
                    }
                    if (lists == 1 && enums == 1 && strings == 2 && bools == 2) {
                        userCtor = c;
                        break;
                    }
                }
                if (userCtor == null) continue;
                Class<?>[] p = userCtor.getParameterTypes();
                Object[] args = new Object[p.length];
                for (int i = 0; i < p.length; i++) {
                    Class<?> t = p[i];
                    if (t == List.class) args[i] = newParts;
                    else if (t.isEnum()) args[i] = origin;
                    else if (t == String.class) args[i] = "";
                    else if (t == boolean.class) args[i] = false;
                    else args[i] = null;
                }
                return Reflect.construct(userCtor, args);
            }
        } catch (Throwable t) {
            HookRuntime.log(android.util.Log.WARN, "buildUserMessage failed", t);
        }
        return null;
    }

    public static List<Object> copyObjectList(List<?> list) {
        if (list == null) return null;
        List<Object> out = new ArrayList<>(list.size() + 1);
        out.addAll(list);
        return out;
    }
}
