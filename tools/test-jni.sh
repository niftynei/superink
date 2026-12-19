#!/bin/sh
set -eu
case "$(uname -s)" in
    Darwin) os=darwin; ext=dylib; JAVA_HOME=${JAVA_HOME:-$(/usr/libexec/java_home)} ;;
    Linux) os=linux; ext=so; JAVA_HOME=${JAVA_HOME:-$(dirname "$(dirname "$(readlink -f "$(command -v javac)")")")} ;;
    *) echo "Set up the JNI toolchain for this platform first" >&2; exit 1 ;;
esac
src=android/superink/src/main
mkdir -p build/jni
"${CC:-cc}" -std=c11 -Wall -Wextra -Werror -O2 -shared -fPIC -Iinclude -Icore \
    -I"$JAVA_HOME/include" -I"$JAVA_HOME/include/$os" \
    core/superink.c "$src/cpp/ink_jni.c" -lm -o "build/jni/libsuperink.$ext"
"$JAVA_HOME/bin/javac" -d build/jni "$src/java/dev/superink/InkDocument.java" "$src/java/dev/superink/DrawPathSession.java" \
    "$src/java/dev/superink/InkStore.java" tests/TestStore.java \
    tests/TestDocument.java tests/TestDrawPath.java tools/InkProof.java
"$JAVA_HOME/bin/java" -Xcheck:jni -ea -Djava.library.path=build/jni -cp build/jni dev.superink.TestDocument
"$JAVA_HOME/bin/java" -Xcheck:jni -ea -Djava.library.path=build/jni -cp build/jni dev.superink.TestStore
"$JAVA_HOME/bin/java" -Djava.awt.headless=true -Djava.library.path=build/jni -cp build/jni dev.superink.InkProof
"$JAVA_HOME/bin/java" -ea -cp build/jni dev.superink.TestDrawPath
