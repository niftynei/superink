CFLAGS ?= -O2 -g
WARN = -std=c11 -Wall -Wextra -Wpedantic -Werror
CPPFLAGS += -Iinclude -Icore
SOURCES = core/superink.c
HEADER = include/superink.h core/superink_internal.h
export TMPDIR := $(CURDIR)/build

.PHONY: all test sanitize bench clean
all: build/libsuperink.a

build:
	mkdir -p $@

build/superink.o: $(SOURCES) $(HEADER) | build
	$(CC) $(CPPFLAGS) $(CFLAGS) $(WARN) -c $< -o $@

build/libsuperink.a: build/superink.o
	$(AR) rcs $@ $<

build/test_core: tests/test_core.c build/libsuperink.a $(HEADER)
	$(CC) $(CPPFLAGS) $(CFLAGS) $(WARN) $< build/libsuperink.a -lm -o $@

test: build/test_core
	./build/test_core

sanitize: | build
	$(CC) $(CPPFLAGS) $(WARN) -O1 -g -fsanitize=address,undefined -fno-omit-frame-pointer tests/test_core.c $(SOURCES) -lm -o build/test_sanitize
	./build/test_sanitize

bench: build/libsuperink.a
	$(CC) $(CPPFLAGS) $(CFLAGS) $(WARN) tools/bench.c build/libsuperink.a -lm -o build/bench
	./build/bench

clean:
	rm -rf build

.PHONY: test-jni
test-jni: | build
	./tools/test-jni.sh
