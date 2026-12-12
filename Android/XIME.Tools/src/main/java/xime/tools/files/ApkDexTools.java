package xime.tools.files;

import com.android.tools.smali.dexlib2.AccessFlags;
import com.android.tools.smali.dexlib2.Opcode;
import com.android.tools.smali.dexlib2.Opcodes;
import com.android.tools.smali.dexlib2.builder.BuilderInstruction;
import com.android.tools.smali.dexlib2.builder.MutableMethodImplementation;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction21c;
import com.android.tools.smali.dexlib2.builder.instruction.BuilderInstruction35c;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedClassDef;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.ClassDef;
import com.android.tools.smali.dexlib2.iface.Field;
import com.android.tools.smali.dexlib2.iface.Method;
import com.android.tools.smali.dexlib2.iface.MethodImplementation;
import com.android.tools.smali.dexlib2.iface.instruction.Instruction;
import com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.RegisterRangeInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.TwoRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.ThreeRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.instruction.FiveRegisterInstruction;
import com.android.tools.smali.dexlib2.iface.reference.FieldReference;
import com.android.tools.smali.dexlib2.iface.reference.MethodReference;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import com.android.tools.smali.dexlib2.immutable.ImmutableClassDef;
import com.android.tools.smali.dexlib2.immutable.ImmutableMethod;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableMethodReference;
import com.android.tools.smali.dexlib2.immutable.reference.ImmutableStringReference;
import com.android.tools.smali.dexlib2.rewriter.DexRewriter;
import com.android.tools.smali.dexlib2.rewriter.FieldReferenceRewriter;
import com.android.tools.smali.dexlib2.rewriter.MethodReferenceRewriter;
import com.android.tools.smali.dexlib2.rewriter.Rewriter;
import com.android.tools.smali.dexlib2.rewriter.RewriterModule;
import com.android.tools.smali.dexlib2.rewriter.Rewriters;
import com.android.tools.smali.dexlib2.rewriter.TypeRewriter;
import com.android.tools.smali.dexlib2.util.MethodUtil;
import com.android.tools.smali.dexlib2.writer.io.MemoryDataStore;
import com.android.tools.smali.dexlib2.writer.pool.DexPool;
import com.reandroid.apk.ApkModule;
import com.reandroid.apk.DexFileInputSource;
import com.reandroid.archive.ByteInputSource;
import com.reandroid.arsc.chunk.xml.AndroidManifestBlock;
import com.reandroid.arsc.chunk.xml.ResXmlAttribute;
import com.reandroid.arsc.chunk.xml.ResXmlElement;
import com.reandroid.arsc.value.ValueType;

import java.io.BufferedInputStream;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Pure-Java DEX rewriting helpers for {@link ApkTools}: DEX anti-confusion, string decryption,
 * DocumentsProvider injection, and method entry log injection.
 */
final class ApkDexTools {
    private static final String DOC_PROVIDER_CLASS = "xime.injected.AppDataDocumentsProvider";
    private static final String DOC_PROVIDER_DESC = "Lxime/injected/AppDataDocumentsProvider;";
    private static final String DOC_PROVIDER_RES = "/xime/tools/files/doc_provider.dex";

    private static final Set<String> JAVA_KEYWORDS = new HashSet<>(Arrays.asList(
            "abstract", "assert", "boolean", "break", "byte", "case", "catch", "char", "class",
            "const", "continue", "default", "do", "double", "else", "enum", "extends", "final",
            "finally", "float", "for", "goto", "if", "implements", "import", "instanceof", "int",
            "interface", "long", "native", "new", "package", "private", "protected", "public",
            "return", "short", "static", "strictfp", "super", "switch", "synchronized", "this",
            "throw", "throws", "transient", "try", "void", "volatile", "while", "true", "false", "null"));

    private ApkDexTools() {
    }

    private static final class DexBundle {
        final List<ClassDef> classes = new ArrayList<>();
        Opcodes opcodes;
    }

    private static DexBundle readAllDex(ApkModule apk) throws IOException {
        List<DexFileInputSource> old = apk.listDexFiles();
        if (old.isEmpty()) throw new IOException("This APK has no code (no classes.dex)");
        DexBundle bundle = new DexBundle();
        Set<String> seen = new HashSet<>();
        for (DexFileInputSource source : old) {
            DexBackedDexFile dex;
            try (InputStream stream = new BufferedInputStream(source.openStream())) {
                dex = DexBackedDexFile.fromInputStream(null, stream);
            }
            if (bundle.opcodes == null || dex.getOpcodes().api > bundle.opcodes.api) {
                bundle.opcodes = dex.getOpcodes();
            }
            for (DexBackedClassDef type : dex.getClasses()) {
                if (seen.add(type.getType())) bundle.classes.add(type);
            }
        }
        return bundle;
    }

    private static void writeAllDex(ApkModule apk, List<ClassDef> classes, Opcodes opcodes) throws IOException {
        List<byte[]> written = new ArrayList<>();
        DexPool pool = new DexPool(opcodes);
        int inPool = 0;
        for (ClassDef type : classes) {
            if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Cancelled");
            pool.mark();
            pool.internClass(type);
            if (inPool > 0 && pool.hasOverflowed()) {
                pool.reset();
                written.add(poolBytes(pool));
                pool = new DexPool(opcodes);
                pool.internClass(type);
                inPool = 0;
            }
            inPool++;
        }
        written.add(poolBytes(pool));
        for (DexFileInputSource source : new ArrayList<>(apk.listDexFiles())) {
            apk.getZipEntryMap().remove(source.getAlias());
        }
        for (int i = 0; i < written.size(); i++) {
            apk.add(new ByteInputSource(written.get(i), i == 0 ? "classes.dex" : "classes" + (i + 1) + ".dex"));
        }
    }

    private static byte[] poolBytes(DexPool pool) throws IOException {
        MemoryDataStore store = new MemoryDataStore();
        pool.writeTo(store);
        return Arrays.copyOf(store.getBuffer(), store.getSize());
    }

    private static boolean isFrameworkType(String desc) {
        return desc.startsWith("Landroid/") || desc.startsWith("Landroidx/")
                || desc.startsWith("Ljava/") || desc.startsWith("Ljavax/")
                || desc.startsWith("Lkotlin/") || desc.startsWith("Lkotlinx/")
                || desc.startsWith("Ldalvik/") || desc.startsWith("Lcom/google/android/");
    }

    private static boolean isConfusedName(String name) {
        if (name == null || name.isEmpty()) return true;
        if (JAVA_KEYWORDS.contains(name)) return true;
        for (int i = 0; i < name.length(); i++) {
            char c = name.charAt(i);
            if (c < 0x20 || c > 0x7E) return true;
            if (i == 0 && !Character.isJavaIdentifierStart(c)) return true;
            if (i > 0 && !Character.isJavaIdentifierPart(c)) return true;
        }
        return false;
    }

    static int deobfuscateDex(File in, File out) throws IOException {
        try (ApkModule apk = ApkModule.loadApkFile(in)) {
            DexBundle bundle = readAllDex(apk);
            Set<String> manifestClasses = new HashSet<>();
            if (apk.hasAndroidManifest()) {
                AndroidManifestBlock manifest = apk.getAndroidManifest();
                String pkg = manifest.getPackageName();
                for (ResXmlElement el : ApkTools.elements(manifest)) {
                    for (ResXmlAttribute attr : ApkTools.attributes(el)) {
                        if (attr.getValueType() == ValueType.STRING && "name".equals(attr.getName())) {
                            String v = attr.getValueAsString();
                            if (v == null || v.isEmpty()) continue;
                            if (v.startsWith(".")) v = pkg + v;
                            else if (v.indexOf('.') < 0 && pkg != null) v = pkg + "." + v;
                            manifestClasses.add("L" + v.replace('.', '/') + ";");
                        }
                    }
                }
            }

            Map<String, String> classMap = new HashMap<>();
            Map<String, String> fieldMap = new HashMap<>();
            Map<String, String> methodMap = new HashMap<>();
            int clsIdx = 1, fldIdx = 1, mtdIdx = 1;
            int cleaned = 0;

            for (ClassDef cls : bundle.classes) {
                String desc = cls.getType();
                if (isFrameworkType(desc)) continue;

                String simple = simpleName(desc);
                if (!manifestClasses.contains(desc) && isConfusedName(simple)) {
                    int slash = desc.lastIndexOf('/');
                    String prefix = slash >= 0 ? desc.substring(0, slash + 1) : "L";
                    String renamed = prefix + "C" + String.format("%04d", clsIdx++) + ";";
                    classMap.put(desc, renamed);
                    cleaned++;
                }

                for (Field f : cls.getFields()) {
                    if (AccessFlags.PRIVATE.isSet(f.getAccessFlags()) && isConfusedName(f.getName())) {
                        String key = desc + "->" + f.getName() + ":" + f.getType();
                        fieldMap.put(key, "f" + String.format("%04d", fldIdx++));
                        cleaned++;
                    }
                }

                for (Method m : cls.getMethods()) {
                    String mn = m.getName();
                    if ("<init>".equals(mn) || "<clinit>".equals(mn)) continue;
                    boolean safeToRename = AccessFlags.PRIVATE.isSet(m.getAccessFlags())
                            || AccessFlags.STATIC.isSet(m.getAccessFlags());
                    if (safeToRename && isConfusedName(mn)) {
                        String key = methodKey(desc, mn, m.getParameterTypes(), m.getReturnType());
                        methodMap.put(key, "m" + String.format("%04d", mtdIdx++));
                        cleaned++;
                    }
                }
            }

            DexRewriter rewriter = new DexRewriter(new RewriterModule() {
                @Override
                public Rewriter<String> getTypeRewriter(Rewriters rewriters) {
                    return new TypeRewriter() {
                        @Override
                        public String rewriteUnwrappedType(String value) {
                            String mapped = classMap.get(value);
                            return mapped != null ? mapped : value;
                        }
                    };
                }

                @Override
                public Rewriter<FieldReference> getFieldReferenceRewriter(Rewriters rewriters) {
                    return new FieldReferenceRewriter(rewriters) {
                        @Override
                        public FieldReference rewrite(FieldReference ref) {
                            String key = ref.getDefiningClass() + "->" + ref.getName() + ":" + ref.getType();
                            String mapped = fieldMap.get(key);
                            if (mapped == null) return super.rewrite(ref);
                            return new RewrittenFieldReference(ref) {
                                @Override
                                public String getName() {
                                    return mapped;
                                }
                            };
                        }
                    };
                }

                @Override
                public Rewriter<MethodReference> getMethodReferenceRewriter(Rewriters rewriters) {
                    return new MethodReferenceRewriter(rewriters) {
                        @Override
                        public MethodReference rewrite(MethodReference ref) {
                            String key = methodKey(ref.getDefiningClass(), ref.getName(),
                                    ref.getParameterTypes(), ref.getReturnType());
                            String mapped = methodMap.get(key);
                            if (mapped == null) return super.rewrite(ref);
                            return new RewrittenMethodReference(ref) {
                                @Override
                                public String getName() {
                                    return mapped;
                                }
                            };
                        }
                    };
                }
            });

            List<ClassDef> outClasses = new ArrayList<>(bundle.classes.size());
            for (ClassDef cls : bundle.classes) {
                ClassDef rewritten = rewriter.getClassDefRewriter().rewrite(cls);
                String src = rewritten.getSourceFile();
                if (src == null || src.isEmpty() || isConfusedName(src.replace(".java", "").replace(".kt", ""))) {
                    String restoredSrc = simpleName(rewritten.getType()) + ".java";
                    rewritten = new ImmutableClassDef(
                            rewritten.getType(),
                            rewritten.getAccessFlags(),
                            rewritten.getSuperclass(),
                            rewritten.getInterfaces(),
                            restoredSrc,
                            rewritten.getAnnotations(),
                            rewritten.getFields(),
                            rewritten.getMethods());
                    cleaned++;
                }
                outClasses.add(rewritten);
            }

            writeAllDex(apk, outClasses, bundle.opcodes);
            apk.writeApk(out);
            return cleaned;
        }
    }

    private static String simpleName(String desc) {
        String s = desc;
        if (s.startsWith("L")) s = s.substring(1);
        if (s.endsWith(";")) s = s.substring(0, s.length() - 1);
        int slash = s.lastIndexOf('/');
        return slash >= 0 ? s.substring(slash + 1) : s;
    }

    private static String methodKey(String cls, String name, List<? extends CharSequence> params, String ret) {
        StringBuilder sb = new StringBuilder(cls).append("->").append(name).append('(');
        for (CharSequence p : params) sb.append(p);
        return sb.append(')').append(ret).toString();
    }

    /**
     * Scans static string-decryptor methods of signature {@code (String)String} or {@code (String,int)String}
     * that perform pure char/XOR/add/sub/reverse transforms, and replaces constant call sites with plain
     * {@code const-string} instructions.
     */
    static int decryptDexStrings(File in, File out) throws IOException {
        try (ApkModule apk = ApkModule.loadApkFile(in)) {
            DexBundle bundle = readAllDex(apk);
            Map<String, Method> decryptors = new HashMap<>();
            for (ClassDef cls : bundle.classes) {
                if (isFrameworkType(cls.getType())) continue;
                for (Method m : cls.getMethods()) {
                    if (!AccessFlags.STATIC.isSet(m.getAccessFlags())) continue;
                    if (!"Ljava/lang/String;".equals(m.getReturnType())) continue;
                    MethodImplementation impl = m.getImplementation();
                    if (impl == null) continue;
                    List<? extends CharSequence> params = m.getParameterTypes();
                    boolean sig1 = params.size() == 1 && "Ljava/lang/String;".equals(params.get(0).toString());
                    boolean sig2 = params.size() == 2 && "Ljava/lang/String;".equals(params.get(0).toString())
                            && "I".equals(params.get(1).toString());
                    if (sig1 || sig2) {
                        decryptors.put(methodKey(cls.getType(), m.getName(), params, m.getReturnType()), m);
                    }
                }
            }

            int decryptedCount = 0;
            List<ClassDef> outClasses = new ArrayList<>(bundle.classes.size());
            for (ClassDef cls : bundle.classes) {
                if (isFrameworkType(cls.getType()) || decryptors.isEmpty()) {
                    outClasses.add(cls);
                    continue;
                }
                boolean classChanged = false;
                List<Method> newMethods = new ArrayList<>();
                for (Method m : cls.getMethods()) {
                    MethodImplementation impl = m.getImplementation();
                    if (impl == null) {
                        newMethods.add(m);
                        continue;
                    }
                    int[] hits = new int[1];
                    MethodImplementation rewritten = rewriteStringDecryptCalls(impl, decryptors, hits);
                    if (hits[0] > 0) {
                        decryptedCount += hits[0];
                        classChanged = true;
                        newMethods.add(new ImmutableMethod(
                                m.getDefiningClass(), m.getName(), m.getParameters(), m.getReturnType(),
                                m.getAccessFlags(), m.getAnnotations(), m.getHiddenApiRestrictions(), rewritten));
                    } else {
                        newMethods.add(m);
                    }
                }
                if (classChanged) {
                    outClasses.add(new ImmutableClassDef(
                            cls.getType(), cls.getAccessFlags(), cls.getSuperclass(), cls.getInterfaces(),
                            cls.getSourceFile(), cls.getAnnotations(), cls.getFields(), newMethods));
                } else {
                    outClasses.add(cls);
                }
            }

            writeAllDex(apk, outClasses, bundle.opcodes);
            apk.writeApk(out);
            return decryptedCount;
        }
    }

    private static MethodImplementation rewriteStringDecryptCalls(
            MethodImplementation impl, Map<String, Method> decryptors, int[] hits) {
        MutableMethodImplementation mutable = new MutableMethodImplementation(impl);
        List<BuilderInstruction> insns = mutable.getInstructions();
        Map<Integer, String> constStrings = new HashMap<>();
        Map<Integer, Integer> constInts = new HashMap<>();

        for (int i = 0; i < insns.size(); i++) {
            BuilderInstruction insn = insns.get(i);
            Opcode op = insn.getOpcode();
            if (op == Opcode.CONST_STRING || op == Opcode.CONST_STRING_JUMBO) {
                int reg = ((OneRegisterInstruction) insn).getRegisterA();
                String val = ((StringReference) ((ReferenceInstruction) insn).getReference()).getString();
                constStrings.put(reg, val);
                constInts.remove(reg);
            } else if (op == Opcode.CONST_4 || op == Opcode.CONST_16 || op == Opcode.CONST) {
                int reg = ((OneRegisterInstruction) insn).getRegisterA();
                int val = ((NarrowLiteralInstruction) insn).getNarrowLiteral();
                constInts.put(reg, val);
                constStrings.remove(reg);
            } else if (op == Opcode.INVOKE_STATIC && i + 1 < insns.size()
                    && insns.get(i + 1).getOpcode() == Opcode.MOVE_RESULT_OBJECT) {
                MethodReference ref = (MethodReference) ((ReferenceInstruction) insn).getReference();
                String key = methodKey(ref.getDefiningClass(), ref.getName(), ref.getParameterTypes(), ref.getReturnType());
                Method target = decryptors.get(key);
                if (target != null && insn instanceof FiveRegisterInstruction) {
                    FiveRegisterInstruction inv = (FiveRegisterInstruction) insn;
                    String arg0 = constStrings.get(inv.getRegisterC());
                    Integer arg1 = inv.getRegisterCount() >= 2 ? constInts.get(inv.getRegisterD()) : null;
                    if (arg0 != null && (inv.getRegisterCount() == 1 || arg1 != null)) {
                        String plain = evalSimpleDecryptor(target, arg0, arg1);
                        if (plain != null) {
                            int dstReg = ((OneRegisterInstruction) insns.get(i + 1)).getRegisterA();
                            mutable.replaceInstruction(i, new BuilderInstruction21c(
                                    Opcode.CONST_STRING, dstReg, new ImmutableStringReference(plain)));
                            mutable.removeInstruction(i + 1);
                            constStrings.put(dstReg, plain);
                            hits[0]++;
                            continue;
                        }
                    }
                }
                constStrings.clear();
                constInts.clear();
            } else if (op.setsRegister() && insn instanceof OneRegisterInstruction) {
                int reg = ((OneRegisterInstruction) insn).getRegisterA();
                constStrings.remove(reg);
                constInts.remove(reg);
            } else if (op.canContinue() && (op.name.startsWith("goto") || op.name.startsWith("if-"))) {
                constStrings.clear();
                constInts.clear();
            }
        }
        return mutable;
    }

    /**
     * Bounded micro-evaluator for pure static string decryptors (XOR/add/sub char-array loops).
     */
    private static String evalSimpleDecryptor(Method method, String input, Integer keyArg) {
        MethodImplementation impl = method.getImplementation();
        if (impl == null) return null;
        List<Instruction> code = new ArrayList<>();
        Map<Integer, Integer> offsetToIndex = new HashMap<>();
        int off = 0;
        for (Instruction insn : impl.getInstructions()) {
            offsetToIndex.put(off, code.size());
            code.add(insn);
            off += insn.getCodeUnits();
        }
        int regCount = impl.getRegisterCount();
        int paramRegs = MethodUtil.getParameterRegisterCount(method);
        Object[] regs = new Object[regCount];
        int p0 = regCount - paramRegs;
        regs[p0] = input;
        if (keyArg != null && p0 + 1 < regCount) regs[p0 + 1] = keyArg;

        Object lastResult = null;
        int pc = 0;
        int curOff = 0;
        int[] offsets = new int[code.size()];
        for (int i = 0; i < code.size(); i++) {
            offsets[i] = curOff;
            curOff += code.get(i).getCodeUnits();
        }

        for (int step = 0; step < 10000 && pc >= 0 && pc < code.size(); step++) {
            Instruction insn = code.get(pc);
            Opcode op = insn.getOpcode();
            switch (op) {
                case CONST_4:
                case CONST_16:
                case CONST:
                    regs[((OneRegisterInstruction) insn).getRegisterA()] = ((NarrowLiteralInstruction) insn).getNarrowLiteral();
                    pc++;
                    break;
                case CONST_STRING:
                case CONST_STRING_JUMBO:
                    regs[((OneRegisterInstruction) insn).getRegisterA()] =
                            ((StringReference) ((ReferenceInstruction) insn).getReference()).getString();
                    pc++;
                    break;
                case MOVE:
                case MOVE_FROM16:
                case MOVE_OBJECT:
                case MOVE_OBJECT_FROM16:
                    regs[((TwoRegisterInstruction) insn).getRegisterA()] = regs[((TwoRegisterInstruction) insn).getRegisterB()];
                    pc++;
                    break;
                case MOVE_RESULT:
                case MOVE_RESULT_OBJECT:
                    regs[((OneRegisterInstruction) insn).getRegisterA()] = lastResult;
                    pc++;
                    break;
                case ARRAY_LENGTH: {
                    TwoRegisterInstruction t = (TwoRegisterInstruction) insn;
                    Object arr = regs[t.getRegisterB()];
                    if (arr instanceof char[]) regs[t.getRegisterA()] = ((char[]) arr).length;
                    else if (arr instanceof byte[]) regs[t.getRegisterA()] = ((byte[]) arr).length;
                    else return null;
                    pc++;
                    break;
                }
                case NEW_ARRAY: {
                    TwoRegisterInstruction t = (TwoRegisterInstruction) insn;
                    String type = ((ReferenceInstruction) insn).getReference().toString();
                    int len = asInt(regs[t.getRegisterB()]);
                    if (len < 0 || len > 4096) return null;
                    if ("[C".equals(type)) regs[t.getRegisterA()] = new char[len];
                    else if ("[B".equals(type)) regs[t.getRegisterA()] = new byte[len];
                    else return null;
                    pc++;
                    break;
                }
                case AGET_CHAR: {
                    ThreeRegisterInstruction t = (ThreeRegisterInstruction) insn;
                    char[] arr = (char[]) regs[t.getRegisterB()];
                    regs[t.getRegisterA()] = (int) arr[asInt(regs[t.getRegisterC()])];
                    pc++;
                    break;
                }
                case APUT_CHAR: {
                    ThreeRegisterInstruction t = (ThreeRegisterInstruction) insn;
                    char[] arr = (char[]) regs[t.getRegisterB()];
                    arr[asInt(regs[t.getRegisterC()])] = (char) asInt(regs[t.getRegisterA()]);
                    pc++;
                    break;
                }
                case XOR_INT:
                case XOR_INT_2ADDR: {
                    int a = ((OneRegisterInstruction) insn).getRegisterA();
                    int b = (op == Opcode.XOR_INT) ? ((ThreeRegisterInstruction) insn).getRegisterB() : a;
                    int c = (op == Opcode.XOR_INT) ? ((ThreeRegisterInstruction) insn).getRegisterC() : ((TwoRegisterInstruction) insn).getRegisterB();
                    regs[a] = asInt(regs[b]) ^ asInt(regs[c]);
                    pc++;
                    break;
                }
                case XOR_INT_LIT8:
                case XOR_INT_LIT16: {
                    TwoRegisterInstruction t = (TwoRegisterInstruction) insn;
                    regs[t.getRegisterA()] = asInt(regs[t.getRegisterB()]) ^ ((NarrowLiteralInstruction) insn).getNarrowLiteral();
                    pc++;
                    break;
                }
                case ADD_INT_LIT8:
                case ADD_INT_LIT16: {
                    TwoRegisterInstruction t = (TwoRegisterInstruction) insn;
                    regs[t.getRegisterA()] = asInt(regs[t.getRegisterB()]) + ((NarrowLiteralInstruction) insn).getNarrowLiteral();
                    pc++;
                    break;
                }
                case SUB_INT: {
                    ThreeRegisterInstruction t = (ThreeRegisterInstruction) insn;
                    regs[t.getRegisterA()] = asInt(regs[t.getRegisterB()]) - asInt(regs[t.getRegisterC()]);
                    pc++;
                    break;
                }
                case INT_TO_CHAR: {
                    TwoRegisterInstruction t = (TwoRegisterInstruction) insn;
                    regs[t.getRegisterA()] = (int) ((char) asInt(regs[t.getRegisterB()]));
                    pc++;
                    break;
                }
                case NEW_INSTANCE: {
                    String type = ((ReferenceInstruction) insn).getReference().toString();
                    if ("Ljava/lang/String;".equals(type)) {
                        regs[((OneRegisterInstruction) insn).getRegisterA()] = "";
                    } else if ("Ljava/lang/StringBuilder;".equals(type)) {
                        regs[((OneRegisterInstruction) insn).getRegisterA()] = new StringBuilder();
                    } else {
                        return null;
                    }
                    pc++;
                    break;
                }
                case INVOKE_VIRTUAL:
                case INVOKE_DIRECT: {
                    MethodReference ref = (MethodReference) ((ReferenceInstruction) insn).getReference();
                    int[] args = invokeArgs(insn);
                    String sig = ref.getDefiningClass() + "->" + ref.getName();
                    if ("Ljava/lang/String;->toCharArray".equals(sig)) {
                        lastResult = ((String) regs[args[0]]).toCharArray();
                    } else if ("Ljava/lang/String;->length".equals(sig)) {
                        lastResult = ((String) regs[args[0]]).length();
                    } else if ("Ljava/lang/String;->charAt".equals(sig)) {
                        lastResult = (int) ((String) regs[args[0]]).charAt(asInt(regs[args[1]]));
                    } else if ("Ljava/lang/String;-><init>".equals(sig) && args.length == 2 && regs[args[1]] instanceof char[]) {
                        regs[args[0]] = new String((char[]) regs[args[1]]);
                    } else if ("Ljava/lang/StringBuilder;-><init>".equals(sig)) {
                        regs[args[0]] = new StringBuilder();
                    } else if ("Ljava/lang/StringBuilder;->append".equals(sig) && args.length == 2) {
                        StringBuilder sb = (StringBuilder) regs[args[0]];
                        Object v = regs[args[1]];
                        if (v instanceof Integer) sb.append((char) ((Integer) v).intValue());
                        else sb.append(v);
                        lastResult = sb;
                    } else if ("Ljava/lang/StringBuilder;->toString".equals(sig)) {
                        lastResult = regs[args[0]].toString();
                    } else {
                        return null;
                    }
                    pc++;
                    break;
                }
                case GOTO:
                case GOTO_16:
                case GOTO_32: {
                    int targetOff = offsets[pc] + ((com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction) insn).getCodeOffset();
                    Integer next = offsetToIndex.get(targetOff);
                    if (next == null) return null;
                    pc = next;
                    break;
                }
                case IF_GE:
                case IF_LT:
                case IF_EQ:
                case IF_NE:
                case IF_GT:
                case IF_LE: {
                    TwoRegisterInstruction t = (TwoRegisterInstruction) insn;
                    int a = asInt(regs[t.getRegisterA()]);
                    int b = asInt(regs[t.getRegisterB()]);
                    boolean take = (op == Opcode.IF_GE && a >= b) || (op == Opcode.IF_LT && a < b)
                            || (op == Opcode.IF_EQ && a == b) || (op == Opcode.IF_NE && a != b)
                            || (op == Opcode.IF_GT && a > b) || (op == Opcode.IF_LE && a <= b);
                    if (take) {
                        int targetOff = offsets[pc] + ((com.android.tools.smali.dexlib2.iface.instruction.OffsetInstruction) insn).getCodeOffset();
                        Integer next = offsetToIndex.get(targetOff);
                        if (next == null) return null;
                        pc = next;
                    } else {
                        pc++;
                    }
                    break;
                }
                case RETURN_OBJECT: {
                    Object ret = regs[((OneRegisterInstruction) insn).getRegisterA()];
                    return ret instanceof String ? (String) ret : null;
                }
                default:
                    return null;
            }
        }
        return null;
    }

    private static int asInt(Object o) {
        if (o instanceof Number) return ((Number) o).intValue();
        if (o instanceof Character) return (Character) o;
        return 0;
    }

    private static int[] invokeArgs(Instruction insn) {
        if (insn instanceof FiveRegisterInstruction) {
            FiveRegisterInstruction f = (FiveRegisterInstruction) insn;
            int n = f.getRegisterCount();
            int[] all = {f.getRegisterC(), f.getRegisterD(), f.getRegisterE(), f.getRegisterF(), f.getRegisterG()};
            return Arrays.copyOf(all, n);
        }
        if (insn instanceof RegisterRangeInstruction) {
            RegisterRangeInstruction r = (RegisterRangeInstruction) insn;
            int[] res = new int[r.getRegisterCount()];
            for (int i = 0; i < res.length; i++) res[i] = r.getStartRegister() + i;
            return res;
        }
        return new int[0];
    }

    static void injectDocumentsProvider(File in, File out) throws IOException {
        try (ApkModule apk = ApkModule.loadApkFile(in)) {
            if (!apk.hasAndroidManifest()) throw new IOException("This APK has no AndroidManifest.xml");
            AndroidManifestBlock manifest = apk.getAndroidManifest();
            String pkg = manifest.getPackageName();
            if (pkg == null || pkg.isEmpty()) throw new IOException("Cannot read package name from manifest");

            String authority = pkg + ".xime.files";
            ResXmlElement application = manifest.getApplicationElement();
            if (application == null) throw new IOException("Manifest has no <application> element");

            for (ResXmlElement el : ApkTools.elements(manifest)) {
                if ("provider".equals(el.getName())) {
                    for (ResXmlAttribute attr : ApkTools.attributes(el)) {
                        if ("name".equals(attr.getName()) && DOC_PROVIDER_CLASS.equals(attr.getValueAsString())) {
                            throw new IOException("Document provider is already injected in this APK");
                        }
                    }
                }
            }

            // 1. Load precompiled doc_provider.dex and merge into APK DEXes
            DexBundle bundle = readAllDex(apk);
            try (InputStream res = ApkDexTools.class.getResourceAsStream(DOC_PROVIDER_RES)) {
                if (res == null) throw new IOException("Missing embedded doc_provider.dex resource");
                DexBackedDexFile injectedDex = DexBackedDexFile.fromInputStream(null, new BufferedInputStream(res));
                for (DexBackedClassDef cls : injectedDex.getClasses()) {
                    if (DOC_PROVIDER_DESC.equals(cls.getType())) {
                        bundle.classes.add(cls);
                    }
                }
            }
            writeAllDex(apk, bundle.classes, bundle.opcodes);

            // 2. Register <provider> in AndroidManifest.xml
            ResXmlElement provider = application.newElement("provider");
            provider.getOrCreateAndroidAttribute("name", AndroidManifestBlock.ID_name).setValueAsString(DOC_PROVIDER_CLASS);
            provider.getOrCreateAndroidAttribute("authorities", AndroidManifestBlock.ID_authorities).setValueAsString(authority);
            provider.getOrCreateAndroidAttribute("exported", AndroidManifestBlock.ID_exported).setValueAsBoolean(true);
            provider.getOrCreateAndroidAttribute("grantUriPermissions", 0x0101001b).setValueAsBoolean(true);
            provider.getOrCreateAndroidAttribute("permission", 0x01010006)
                    .setValueAsString("android.permission.MANAGE_DOCUMENTS");
            ResXmlElement filter = provider.newElement("intent-filter");
            ResXmlElement action = filter.newElement("action");
            action.getOrCreateAndroidAttribute("name", AndroidManifestBlock.ID_name)
                    .setValueAsString("android.content.action.DOCUMENTS_PROVIDER");

            manifest.refreshFull();
            apk.writeApk(out);
        }
    }

    static int injectMethodLogs(File in, File out, String classPrefix) throws IOException {
        try (ApkModule apk = ApkModule.loadApkFile(in)) {
            String prefix = classPrefix == null ? "" : classPrefix.trim();
            if (prefix.isEmpty() && apk.hasAndroidManifest()) {
                prefix = apk.getAndroidManifest().getPackageName();
            }
            String descPrefix = prefix == null || prefix.isEmpty()
                    ? "L"
                    : "L" + prefix.replace('.', '/');

            DexBundle bundle = readAllDex(apk);
            MethodReference logD = new ImmutableMethodReference(
                    "Landroid/util/Log;", "d",
                    Arrays.asList("Ljava/lang/String;", "Ljava/lang/String;"), "I");
            ImmutableStringReference tagRef = new ImmutableStringReference("XIME");

            int injected = 0;
            List<ClassDef> outClasses = new ArrayList<>(bundle.classes.size());
            for (ClassDef cls : bundle.classes) {
                String type = cls.getType();
                if (!type.startsWith(descPrefix) || isFrameworkType(type)) {
                    outClasses.add(cls);
                    continue;
                }
                boolean classChanged = false;
                List<Method> newMethods = new ArrayList<>();
                for (Method m : cls.getMethods()) {
                    MethodImplementation impl = m.getImplementation();
                    if (impl == null || "<clinit>".equals(m.getName())
                            || AccessFlags.SYNTHETIC.isSet(m.getAccessFlags())
                            || AccessFlags.BRIDGE.isSet(m.getAccessFlags())) {
                        newMethods.add(m);
                        continue;
                    }
                    int paramRegs = MethodUtil.getParameterRegisterCount(m);
                    int locals = impl.getRegisterCount() - paramRegs;
                    // Only inject when v0 and v1 are free local registers (never touching parameter registers p0..pN).
                    if (locals < 2) {
                        newMethods.add(m);
                        continue;
                    }
                    MutableMethodImplementation mutable = new MutableMethodImplementation(impl);
                    String label = simpleName(type) + "." + m.getName();
                    mutable.addInstruction(0, new BuilderInstruction21c(Opcode.CONST_STRING, 0, tagRef));
                    mutable.addInstruction(1, new BuilderInstruction21c(Opcode.CONST_STRING, 1, new ImmutableStringReference(label)));
                    mutable.addInstruction(2, new BuilderInstruction35c(Opcode.INVOKE_STATIC, 2, 0, 1, 0, 0, 0, logD));
                    newMethods.add(new ImmutableMethod(
                            m.getDefiningClass(), m.getName(), m.getParameters(), m.getReturnType(),
                            m.getAccessFlags(), m.getAnnotations(), m.getHiddenApiRestrictions(), mutable));
                    classChanged = true;
                    injected++;
                }
                if (classChanged) {
                    outClasses.add(new ImmutableClassDef(
                            cls.getType(), cls.getAccessFlags(), cls.getSuperclass(), cls.getInterfaces(),
                            cls.getSourceFile(), cls.getAnnotations(), cls.getFields(), newMethods));
                } else {
                    outClasses.add(cls);
                }
            }
            if (injected == 0) {
                throw new IOException("No injectable methods matched \"" + prefix + "\"");
            }
            writeAllDex(apk, outClasses, bundle.opcodes);
            apk.writeApk(out);
            return injected;
        }
    }
}
