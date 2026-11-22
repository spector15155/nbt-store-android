package dev.nbt.workbench;

/** The archive or manifest is not an nbtpkg this app accepts. */
final class NbtpkgFormatException extends Exception {
    final String code;
    NbtpkgFormatException(String code,String message){super(message);this.code=code;}
}
