package dev.lumen.chat;

import java.lang.management.ManagementFactory;
import java.util.Arrays;

/** Desktop-only allocation benchmark on the exact candidate and baseline jars. */
public class Compare {
    private static volatile SourceChange sink;

    public static void main(String[] args) {
        var meter = (com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();
        if (!meter.isThreadAllocatedMemorySupported()) throw new UnsupportedOperationException();
        meter.setThreadAllocatedMemoryEnabled(true);
        long tid = Thread.currentThread().getId();
        String common = "Один тестовый абзац.\n".repeat(5000);
        String first = common+"Май"+common;
        String next = common+"Июнь"+common;
        long[] bytes=new long[41];
        long[] nanos=new long[41];
        for (int i=-100;i<bytes.length;i++){
            long start=meter.getThreadAllocatedBytes(tid);
            long now=System.nanoTime();
            sink=SourceChange.Companion.between(first,next);
            if(i>=0){
                nanos[i]=System.nanoTime()-now;
                bytes[i]=meter.getThreadAllocatedBytes(tid)-start;
            }
            if(sink.getLine()!=5001 || !sink.getRemoved().equals("Май") || !sink.getAdded().equals("Июнь"))
                throw new AssertionError();
        }
        Arrays.sort(bytes);
        Arrays.sort(nanos);
        System.out.printf("chars=%d median_allocated_bytes=%d median_time_ns=%d%n",first.length(),bytes[20],nanos[20]);
    }
}
