package net.vulkanmod.visuals.shaderpack;

import java.util.Arrays;
import java.util.HashMap;
import java.util.Map;

/**
 * 2026-12-09: what a pack reads without writing it reads as zero, as under the GL drivers packs are made on. Arc leaves its water's
 * {@code material.emission} unset and multiplies it by 20000 lumens: GL gave 0, Vulkan's undefined value turned all water white.
 * Every value the compiler left undefined (OpUndef, wherever it stands) becomes an OpConstantNull of its type in the module's
 * global section, and every function variable without an initializer is initialized with one. Types with no null constant
 * (images, samplers) are left as they are.
 */
final class PackSpirv {
    private static final int MAGIC = 0x07230203;
    private static final int OP_UNDEF = 1, OP_TYPE_BOOL = 20, OP_TYPE_INT = 21, OP_TYPE_FLOAT = 22, OP_TYPE_VECTOR = 23,
            OP_TYPE_MATRIX = 24, OP_TYPE_ARRAY = 28, OP_TYPE_STRUCT = 30, OP_TYPE_POINTER = 32, OP_CONSTANT_NULL = 46,
            OP_FUNCTION = 54, OP_VARIABLE = 59;
    private static final int STORAGE_FUNCTION = 7;

    private PackSpirv() {
    }

    /** The module with its undefined values and uninitialized function variables zero; the same array where there are none. */
    static int[] zeroUndefined(int[] in) {
        if (in.length < 5 || in[0] != MAGIC) return in;
        Map<Integer, int[]> types = new HashMap<>();
        Map<Integer, Integer> pointee = new HashMap<>();
        Map<Integer, Integer> nulls = new HashMap<>();
        int functions = -1;
        for (int i = 5; i < in.length; ) {
            int count = in[i] >>> 16, op = in[i] & 0xffff;
            if (count == 0 || i + count > in.length) return in;
            if (op == OP_FUNCTION) {
                functions = i;
                break;
            }
            if (op >= OP_TYPE_BOOL && op <= OP_TYPE_STRUCT) types.put(in[i + 1], Arrays.copyOfRange(in, i, i + count));
            if (op == OP_TYPE_POINTER) pointee.put(in[i + 1], in[i + 3]);
            if (op == OP_CONSTANT_NULL) nulls.putIfAbsent(in[i + 1], in[i + 2]);
            i += count;
        }
        if (functions < 0) return in;

        Words global = new Words(in.length), added = new Words(16), body = new Words(in.length - functions + 16);
        int bound = in[3];
        boolean changed = false;
        for (int i = 5; i < in.length; ) {
            int count = in[i] >>> 16, op = in[i] & 0xffff;
            if (count == 0 || i + count > in.length) return in;
            boolean inGlobal = i < functions;
            if (op == OP_UNDEF && hasNull(types, in[i + 1])) {
                // Its result defined as a null constant instead, in the global section (an in-function one at its end)
                (inGlobal ? global : added).add((3 << 16) | OP_CONSTANT_NULL, in[i + 1], in[i + 2]);
                changed = true;
            } else if (!inGlobal && op == OP_VARIABLE && count == 4 && in[i + 3] == STORAGE_FUNCTION && pointee.containsKey(in[i + 1])
                    && hasNull(types, pointee.get(in[i + 1]))) {
                int type = pointee.get(in[i + 1]);
                Integer id = nulls.get(type);
                if (id == null) {
                    id = bound++;
                    nulls.put(type, id);
                    added.add((3 << 16) | OP_CONSTANT_NULL, type, id);
                }
                body.add((5 << 16) | OP_VARIABLE, in[i + 1], in[i + 2], in[i + 3], id);
                changed = true;
            } else {
                (inGlobal ? global : body).add(in, i, count);
            }
            i += count;
        }
        if (!changed) return in;
        Words out = new Words(5 + global.size + added.size + body.size);
        out.add(in, 0, 5);
        out.words[3] = bound;
        out.add(global.words, 0, global.size);
        out.add(added.words, 0, added.size);
        out.add(body.words, 0, body.size);
        return Arrays.copyOf(out.words, out.size);
    }

    /** Whether a type has a null constant: a scalar, vector or matrix, or an array or struct of them. */
    private static boolean hasNull(Map<Integer, int[]> types, int id) {
        int[] t = types.get(id);
        if (t == null) return false;
        return switch (t[0] & 0xffff) {
            case OP_TYPE_BOOL, OP_TYPE_INT, OP_TYPE_FLOAT, OP_TYPE_VECTOR, OP_TYPE_MATRIX -> true;
            case OP_TYPE_ARRAY -> hasNull(types, t[2]);
            case OP_TYPE_STRUCT -> {
                for (int k = 2; k < t.length; k++) if (!hasNull(types, t[k])) yield false;
                yield true;
            }
            default -> false;
        };
    }

    private static final class Words {
        int[] words;
        int size;

        Words(int capacity) {
            this.words = new int[Math.max(capacity, 4)];
        }

        void add(int... w) {
            add(w, 0, w.length);
        }

        void add(int[] from, int at, int count) {
            if (this.size + count > this.words.length) this.words = Arrays.copyOf(this.words, Math.max(this.words.length * 2, this.size + count));
            System.arraycopy(from, at, this.words, this.size, count);
            this.size += count;
        }
    }
}
