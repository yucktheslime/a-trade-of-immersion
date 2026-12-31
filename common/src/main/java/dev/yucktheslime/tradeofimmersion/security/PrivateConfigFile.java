package dev.yucktheslime.tradeofimmersion.security;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.nio.file.attribute.PosixFilePermissions;

/** Create credentials config with owner-only POSIX mode from the first write, preserving Windows ACL inheritance. */
public final class PrivateConfigFile {
    private PrivateConfigFile(){}
    public static void write(Path path,String content) throws IOException {
        Files.createDirectories(path.getParent());
        Path tmp;
        try {tmp=Files.createTempFile(path.getParent(),".toi-config-", ".tmp", PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rw-------")));}
        catch(UnsupportedOperationException e){tmp=Files.createTempFile(path.getParent(),".toi-config-", ".tmp");}
        try {
            Files.writeString(tmp,content,StandardCharsets.UTF_8);
            try{Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
            catch(AtomicMoveNotSupportedException e){Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING);}
        } finally {Files.deleteIfExists(tmp);}
    }
}
