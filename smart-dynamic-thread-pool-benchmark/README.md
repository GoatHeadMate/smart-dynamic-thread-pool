# 性能基准模块

该模块只用于比较当前 Starter 的队列后端和提交路径，不被任何生产模块依赖。

默认生产路径仍是 `RESIZABLE + LOCKED`。`ARRAY` 不支持运行期修改队列容量，`PERMIT`
只用于实验和对照，不能仅凭一次 smoke 结果切换生产默认值。

使用用户指定的 Maven：

```bash
/e/Softwares/apache-maven-3.9.16/bin/mvn.cmd -pl smart-dynamic-thread-pool-benchmark -am package
```

运行提交基准：

```bash
java -jar smart-dynamic-thread-pool-benchmark/target/smart-dynamic-thread-pool-benchmark-1.0-SNAPSHOT-benchmarks.jar \
  SubmitPathBenchmark -f 3 -wi 5 -i 10 -rf json -rff target/jmh-submit.json
```

运行直接队列竞争基准：

```bash
java -jar smart-dynamic-thread-pool-benchmark/target/smart-dynamic-thread-pool-benchmark-1.0-SNAPSHOT-benchmarks.jar \
  QueueContentionBenchmark -f 3 -wi 5 -i 10 -rf json -rff target/jmh-queue.json
```

原项目基线不作为生产依赖打包。需要比较原项目时，使用同一组 JMH 参数在单独的 baseline adapter/夹具上运行，并记录源文件哈希、JDK、CPU 和 JVM 参数。
