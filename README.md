# NettyRPC

NettyRPC 是一个基于 Java 21、Netty 和 Spring 的 RPC 框架。服务端把 Java 接口注册到 Nacos，客户端通过 `@KettyRpcRef` 注入接口代理。每次调用从健康实例列表中轮询选址，复用到该地址的 TCP 连接，并按请求 ID 匹配响应。

## 在本机跑通示例

准备 JDK 21 和 Maven 3.9。服务端和客户端都在本机运行时，可以按下面的步骤调用示例里的 `Method1.insert()` 和 `Method2.method2()`。

1. **启动 Nacos。** 按官方单机指南启动本地开发实例，让示例能通过 `127.0.0.1:8848` 注册和发现服务。项目使用 Nacos Java 客户端 `3.2.3`。Nacos 3 的控制台默认占用 `8080`，所以下面让 RPC 服务监听 `9090`。[Nacos 3.2 快速开始](https://nacos.io/docs/v3.2/quickstart/quick-start/)

2. **构建并准备运行依赖。** 在仓库根目录执行。第一条命令运行测试，并把各模块安装到本地 Maven 仓库。第二条把示例运行所需的 JAR 复制到 `rpc-demo/target/dependency/`。

   ```sh
   mvn clean install
   mvn -pl rpc-demo org.apache.maven.plugins:maven-dependency-plugin:3.8.1:copy-dependencies "-DincludeScope=runtime"
   ```

3. **启动服务端。** 在仓库根目录打开终端运行下面的命令。这里的 `127.0.0.1` 是发布给同机客户端的 RPC 地址。以下两条 `java` 命令使用 Windows 类路径分隔符 `;`，在 Linux 或 macOS 上请将其换成 `:`。

   ```sh
   java "-Dkettyrpc.port=9090" "-Dkettyrpc.advertise-ip=127.0.0.1" -cp "rpc-demo/target/classes;rpc-demo/target/dependency/*" org.ktp.server.ServerConfig
   ```

4. **发起调用。** 保持服务端运行，在仓库根目录另开一个终端启动客户端。客户端会依次打印两个远程方法的返回值，随后打印 `bean: OK`。体验结束后可用 Ctrl+C 停止两个进程。

   ```sh
   java -cp "rpc-demo/target/classes;rpc-demo/target/dependency/*" org.ktp.client.CliConfig
   ```

使用 IntelliJ IDEA 时，也可以导入根 `pom.xml`，直接运行两个入口。在服务端运行配置的 **VM options** 中填写 `-Dkettyrpc.port=9090 -Dkettyrpc.advertise-ip=127.0.0.1`，等服务注册完成后再运行客户端。[服务端入口](rpc-demo/src/main/java/org/ktp/server/ServerConfig.java) · [客户端入口](rpc-demo/src/main/java/org/ktp/client/CliConfig.java)

## 配置

以下配置均可省略，由 Spring `Environment` 读取。示例使用 JVM 的 `-D键=值` 传入配置。两端连接其他 Nacos 实例时，都要设置 `-Dnacos.addr=主机:端口`。

| 配置项 | 生效端 | 默认值 | 用途 |
| --- | --- | --- | --- |
| `kettyrpc.port` | 服务端 | `8080` | Netty 接收 RPC 请求的 TCP 端口。设为 `0` 时由系统分配空闲端口，服务端会把实际端口注册到 Nacos。 |
| `kettyrpc.shutdown-timeout-ms` | 服务端 | `5000` 毫秒 | 停机摘除实例后，最多等待已接收的请求执行并写回响应的时间。取值须大于等于 `0`。 |
| `kettyrpc.advertise-ip` | 服务端 | 自动选择本机 IPv4 | 发布到 Nacos、供客户端回连的 IP。多网卡、容器或跨主机场景下，请显式填写客户端可达的地址。 |
| `nacos.addr` | 两端 | `127.0.0.1:8848` | Nacos 服务地址，用于注册和订阅实例。 |

服务端在所有本地网络接口上监听 `kettyrpc.port`。`kettyrpc.advertise-ip` 只决定注册到 Nacos 的地址。

**客户端等待一次响应的超时**通过注解配置，默认是 `3000` 毫秒。例如，在接口字段上写 `@KettyRpcRef(timeout = 1500)`，该代理最多等待响应 1.5 秒。计时从取得连接并提交发送后开始。服务发现和建连发生在此之前。

## 接入自己的接口

1. 让服务端和客户端依赖同一份 Java 接口和参数、返回值类型。
2. 在实现类上加 `@KettyRpcService`，在服务端配置类上用 `@EnableKettyRpcService` 扫描实现类所在的包。[示例实现](rpc-demo/src/main/java/org/ktp/server/ServerTemp.java)
3. 在调用方类上加 `@KettyRpcClass`，给要注入的接口字段加 `@KettyRpcRef`，并用 `@EnableKettyRpcCli` 扫描调用方所在的包。如果服务端设置了 `group` 或 `version`，客户端应使用相同的值。[示例调用方](rpc-demo/src/main/java/org/ktp/client/ClientTemp.java)

两端应使用相同的协议版本。当前 `KRPC` 协议使用 Kryo 编码，请求体和响应体的上限均为 1 MiB。当前实现面向调用方可信的网络环境。[协议定义](rpc-core/src/main/java/org/nettyrpc/netty/codec/RpcProtocol.java)

## 运行测试

在根目录执行 `mvn clean verify`。测试覆盖协议拆包、连接复用与重建、健康实例轮询，以及服务上线和停机时的在途请求处理。注册发现测试使用模拟的 Nacos 客户端，执行测试时无需启动 Nacos。[测试源码](rpc-core/src/test/java/org/nettyrpc)

## 许可证

本项目采用 [Apache License 2.0](LICENSE)。
