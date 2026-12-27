package common;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/** Formato "strlist" de protocolo.md. E tambem o formato dos agentes. */
public class Wire {
    public static void writeStrList(PayloadWriter out, List<String> list) throws IOException {
        out.writeInt(list.size());
        for (String s : list)
            out.writeUTF(s);
    }

    public static List<String> readStrList(PayloadReader in) throws IOException {
        int count = in.readInt();
        if (count < 0)
            throw new IOException("invalid list size: " + count);
        // sem reservar "count" posicoes: o valor vem da rede
        List<String> list = new ArrayList<>();
        for (int i = 0; i < count; i++)
            list.add(in.readUTF());
        return list;
    }

    /** Bytes que uma lista ocupa. */
    public static long size(List<String> list) {
        long size = 4;
        for (String s : list)
            size += 2 + utfLength(s);
        return size;
    }

    /** Bytes que o writeUTF usa para o texto, sem contar os 2 do tamanho. */
    public static int utfLength(String s) {
        int length = 0;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= 1 && c <= 0x7f)
                length += 1;
            else if (c <= 0x7ff)
                length += 2;
            else
                length += 3;
        }
        return length;
    }
}