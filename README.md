<div align="center">

# KettyRPC

**基于 Netty + Spring + Nacos 实现的轻量级 Java RPC 框架**

通过注解暴露和引用远程服务，让跨进程调用尽可能接近本地 Java 方法调用。

![Java](https://img.shields.io/badge/Java-21-ED8B00?logo=openjdk&logoColor=white)
![Netty](https://img.shields.io/badge/Netty-4.2.1.Final-0088CC)
![Spring](https://img.shields.io/badge/Spring_Context-7.0.5-6DB33F?logo=spring&logoColor=white)
![Nacos](https://img.shields.io/badge/Nacos_Client-3.2.3-1687D9)
![Maven](https://img.shields.io/badge/Build-Maven-C71A36?logo=apachemaven&logoColor=white)

[项目介绍](#项目介绍) · [核心特性](#核心特性) · [架构设计](#架构设计) · [快速开始](#快速开始) · [核心实现](#核心实现) · [待完善事项](#待完善事项)

</div>

---

## 项目介绍

**KettyRPC** 是一个基于 Java 实现的 RPC（Remote Procedure Call，远程过程调用）框架。项目使用 **Netty** 构建 TCP 通信链路，以 **Kryo** 序列化请求与响应，通过 **Nacos** 完成服务注册与发现，并结合 **Spring Bean 注册机制、Bean 后置处理器与 JDK 动态代理**，实现基于注解的远程服务调用。

本项目重点探索 RPC 的核心机制：

- 如何把一次 Java 接口方法调用转换成网络请求；
- 如何解决 TCP 字节流的粘包和半包问题；
- 如何在同一连接中发送多个请求，并将响应匹配给正确的调用方；
- 如何让 RPC 服务融入 Spring 容器的扫描、注册和依赖注入流程；
- 如何通过注册中心实现服务发现，以及基于分组、版本的服务区分。

> **定位说明：** 当前是持续完善中的学习型、自研 RPC 框架，README 仅介绍仓库中实际存在的能力，不将其描述为已达到生产级可靠性。

## 核心特性

| 能力 | 当前实现 |
| --- | --- |
| TCP 通信 | 基于 Netty 的 NIO 客户端与服务端 |
| 注解式开发 | `@EnableKettyRpcService`、`@KettyRpcService`、`@EnableKettyRpcCli`、`@KettyRpcClass`、`@KettyRpcRef` |
| 动态代理 | 使用 JDK 动态代理为服务接口生成客户端代理对象 |
| Spring 集成 | 通过 `ImportBeanDefinitionRegistrar`、`FactoryBean`、`InstantiationAwareBeanPostProcessor` 完成服务扫描与注入 |
| 服务注册与发现 | 服务端注册到 Nacos；客户端查询健康实例 |
| 服务分组与版本 | 以 `group + version + 接口全限定名` 作为服务标识 |
| 序列化 | Kryo 序列化；`ThreadLocal<Kryo>` 避免多线程共享 Kryo 实例 |
| 自定义协议 | 4 字节长度字段 + 消息体，解决 TCP 粘包、半包 |
| 请求与响应关联 | `requestId` + `ConcurrentHashMap` + `CompletableFuture` |
| 调用超时 | 客户端等待响应支持毫秒级超时，默认 3000 ms |
| 业务线程隔离 | 服务端使用独立线程池执行目标方法，避免在 Netty I/O 线程直接处理业务逻辑 |
| 实例选择与缓存 | 查询 Nacos 健康实例并轮询选择；服务地址默认缓存 30 秒 |
| 连接复用 | 客户端使用 `Channel` 缓存，复用同一服务地址对应的连接 |

**注意：** 当前业务接口仍以**同步返回**方式调用；Netty 的异步 I/O 与 `CompletableFuture` 用于底层请求关联。实例轮询发生在地址缓存失效后的查询过程中，而非每次请求都轮询一个新实例。

## 技术栈

以下版本来自项目根目录的 `pom.xml`：

| 技术 | 版本 | 作用 |
| --- | --- | --- |
| Java | 21 | 核心开发语言 |
| Netty | 4.2.1.Final | TCP 网络通信、编解码与事件驱动 |
| Spring Context | 7.0.5 | IoC、注解扫描、Bean 注册及注入 |
| Nacos Client | 3.2.3 | 服务注册与发现 |
| Kryo | 2.24.0 | 二进制序列化 |
| Maven | — | 多模块依赖与构建管理 |

项目包含 Netty 4.1/4.2 的 `EventLoopGroup` 适配代码，但目前 `pom.xml` 使用 Netty 4.2.1.Final；并不代表已经针对所有 Netty 4.1 版本完成兼容性验证。

## 架构设计

### 1. 整体架构

```mermaid
flowchart LR
    subgraph Consumer[服务消费者]
        A[业务代码] --> B[接口动态代理]
        B --> C[服务发现与地址缓存]
        B --> D[Netty Client]
    end

    N[(Nacos 注册中心)]

    subgraph Provider[服务提供者]
        E[Netty Server] --> F[业务线程池]
        F --> G[Spring 服务实例]
    end

    C -. 查询健康实例 .-> N
    G -. 注册服务元数据及地址 .-> N
    D <-->|TCP 请求 / 响应| E
```

**Nacos 集成逻辑全部位于 `rpc-core` 内。** 仓库中的 `rpc-registry` 目前是预留模块，尚未承载独立的服务注册或发现实现；Nacos Server 本身属于外部依赖，并不由本项目的该模块启动。

### 2. RPC 调用链路

```mermaid
sequenceDiagram
    participant Biz as 消费者业务代码
    participant Proxy as 接口动态代理
    participant Registry as Nacos / 地址缓存
    participant Client as Netty Client
    participant Server as Netty Server
    participant Pool as 业务线程池
    participant Impl as 服务实现类

    Biz->>Proxy: interface.method(args)
    Proxy->>Registry: 按 group/version/interface 查询地址
    Registry-->>Proxy: ip:port
    Proxy->>Proxy: 生成 requestId 与 RpcRequest
    Proxy->>Client: 先注册 CompletableFuture，再发送请求
    Client->>Server: TCP + Kryo 请求帧
    Server->>Pool: 提交业务任务
    Pool->>Impl: 反射执行目标方法
    Impl-->>Pool: 返回结果
    Pool-->>Client: RpcResponse(requestId, data)
    Client-->>Proxy: 根据 requestId 完成 Future
    Proxy-->>Biz: 返回方法结果
```

> 对已缓存的服务地址，客户端不需要每次都访问 Nacos；Netty 连接也按地址缓存复用。

### 3. 项目模块

```text
KettyRpc/
├── pom.xml                       # Maven 父工程
├── rpc-core/                     # RPC 核心实现
│   └── src/main/java/org/nettyrpc/
│       ├── annotation/           # 服务端与客户端注解
│       ├── netty/                # Netty 通信、编解码、请求处理
│       └── scan/                 # Spring 扫描、代理与 Nacos 集成
├── rpc-common-model/             # RpcRequest、RpcResponse、Kryo 序列化
├── rpc-demo/                     # 服务提供者、消费者示例
└── rpc-registry/                 # 预留模块，目前不承担注册中心职责
```

各模块职责：

- **`rpc-core`**：RPC 通信、服务注册与发现、扫描和代理创建、请求处理、服务地址缓存等核心实现。
- **`rpc-common-model`**：请求/响应数据结构、Kryo 序列化及相关基础工具。
- **`rpc-demo`**：演示服务提供者暴露接口、消费者通过注解引用接口。
- **`rpc-registry`**：目前预留；项目实际注册能力由 `rpc-core` 对接 Nacos 实现。

## 快速开始

### 1. 环境要求

- JDK 21
- Maven
- 已启动且可访问的 Nacos 服务（默认连接 `127.0.0.1:8848`）
- 建议使用 IntelliJ IDEA 运行当前演示入口

### 2. 获取与构建

```bash
git clone https://github.com/JesseLooy/KettyRpc.git
cd KettyRpc
mvn clean install -DskipTests
```

项目目前未在 README 中声明 Maven Central 发布版本。上述命令会将模块构建产物安装到本地 Maven 仓库，以便本地开发工程引用。

### 3. 启动 Nacos

使用你自己的 Nacos 环境，确保消费者和提供者均可访问。默认连接地址是：

```properties
nacos.addr=127.0.0.1:8848
```

注意：该属性是 **Spring Environment 配置项**，不是要求你必须在仓库里创建某个特定配置文件。在 IDE 中可以使用 `-Dnacos.addr=127.0.0.1:8848` 作为 JVM 参数覆盖默认值。

### 4. 启动服务提供者

运行演示入口：

```text
rpc-demo/src/main/java/org/ktp/server/ServerConfig.java
```

该类使用 `@EnableKettyRpcService` 开启服务扫描。服务端默认监听 **8080** 端口：

```properties
kettyrpc.port=8080
nacos.addr=127.0.0.1:8848
```

如需在 IDE 中修改，可设置 VM options：

```text
-Dkettyrpc.port=8080 -Dnacos.addr=127.0.0.1:8848
```

**网络环境限制：** 当前服务端注册 Nacos 时通过 `IpTools.getWlanIp()` 获取 WLAN/Wi-Fi 网卡 IPv4 地址。在只有 `eth0` / `ens*` 等有线网卡的 Linux 环境中，可能因无法找到 WLAN 地址而注册失败。部署这类环境前，应将服务注册 IP 的获取方式调整为适用于当前主机、且消费者可访问的地址。

### 5. 启动服务消费者

确认服务提供者已完成 Nacos 注册后，运行：

```text
rpc-demo/src/main/java/org/ktp/client/CliConfig.java
```

该类通过 `@EnableKettyRpcCli("org.ktp.client")` 扫描客户端组件，并调用 `ClientTemp#test()`。`test()` 内部依次远程调用：

```java
method1.insert();
method2.method2();
```

调用成功后，客户端会输出服务返回的字符串以及 `bean: OK`。具体返回文本以仓库中当前 `ServerTemp` 的实现为准。

> **提示：** 快速开始基于仓库现有示例。它需要 Nacos 配置正确、服务端注册的 IP 可达，且本地依赖和环境兼容；不代表已在所有操作系统与部署拓扑中验证。

## 注解使用

### 1. 服务提供者

首先定义双方共享的 Java 接口：

```java
package org.ktp.server;

public interface Method2 {
    String method2();
}
```

使用 `@KettyRpcService` 标记实现类：

```java
package org.ktp.server;

import org.nettyrpc.annotation.server.KettyRpcService;

@KettyRpcService
public class ExampleService implements Method2 {
    @Override
    public String method2() {
        return "Hello from KettyRPC";
    }
}
```

上述 `ExampleService` 是说明用法的**示例代码**，并非仓库已有的类名。实际演示实现位于 `rpc-demo` 的 `ServerTemp.java`。

在入口启用服务端扫描：

```java
@EnableKettyRpcService
public class ServerConfig {
    public static void main(String[] args) {
        new AnnotationConfigApplicationContext(ServerConfig.class);
    }
}
```

### 2. 服务消费者

标记需要 RPC 注入的客户端类：

```java
@KettyRpcClass
public class ClientTemp {
    @KettyRpcRef
    private Method2 method2;

    public String test() {
        return method2.method2();
    }
}
```

启用扫描并通过 Spring 容器获取对象：

```java
@EnableKettyRpcCli("org.ktp.client")
public class CliConfig {
    public static void main(String[] args) {
        AnnotationConfigApplicationContext context =
                new AnnotationConfigApplicationContext(CliConfig.class);

        ClientTemp client = context.getBean(ClientTemp.class);
        System.out.println(client.test());
    }
}
```

### 3. 分组、版本、超时

服务提供者：

```java
@KettyRpcService(group = "order", version = "v1")
public class OrderServiceImpl implements OrderService {
    // ...
}
```

服务消费者：

```java
@KettyRpcClass(group = "order", version = "v1", timeout = 3000)
public class OrderConsumer {

    @KettyRpcRef
    private OrderService orderService;

    @KettyRpcRef(group = "order", version = "v2", timeout = 5000)
    private OrderService orderServiceV2;
}
```

上面的 `OrderService` 是演示分组与版本配置的接口名称，**不属于当前仓库现成的示例类**。若客户端引用 `v2`，Nacos 中必须存在匹配版本的服务。

服务标识采用：

```text
{group}-{version}-{interfaceFullyQualifiedName}
```

例如：

```text
order-v1-com.example.api.OrderService
```

类上的 `group`、`version` 和 `timeout` 可作为默认值；字段上的非空 `group` / `version`、非零 `timeout` 可以覆盖对应配置。未指定超时时，当前客户端扫描实现默认采用 **3000 ms**。

> 消费者和提供者需要使用兼容的接口定义，尤其是接口全限定名、方法名和参数类型。

## 核心实现

### 1. Spring 扫描与依赖注入

**服务端：** `@EnableKettyRpcService` 导入 `RpcServerScannerRegistrar`，扫描 `@KettyRpcService` 对应实现类，注册 Bean、接口服务键和 Nacos 实例。`RegistryService` 在单例初始化完成后，建立服务键到实际对象的映射。

**客户端：** `@EnableKettyRpcCli` 导入 `RpcClientScannerRegistrar`，扫描 `@KettyRpcClass`，为声明了 `@KettyRpcRef` 的接口注册对应 `RpcFactoryBean`。`KettyRpcBeanPostProcessor` 将生成的代理实例注入字段。

调用接口方法时，代理对象收集接口、方法与参数信息，封装为 `RpcRequest` 后通过 Netty 发送。

### 2. 自定义协议与 TCP 拆包

```text
+-------------------------+---------------------------------------+
| 4 bytes: bodyLength     | bodyLength bytes: Kryo payload        |
+-------------------------+---------------------------------------+
```

解码时先读取 4 字节长度，若数据尚未到齐，则通过 `markReaderIndex()` / `resetReaderIndex()` 回退读取位置，等待后续 TCP 数据。这样能按完整帧解码，而非错误地假设一次 `read` 就对应一个 RPC 消息。

当前**服务端请求解码器**对消息体设置了 **1 MiB** 上限；**客户端响应解码器**尚未设置相同的上限。

请求与响应模型：

| `RpcRequest` 字段 | `RpcResponse` 字段 |
| --- | --- |
| `requestId` | `requestId` |
| `serviceName` | `success` |
| `methodName` | `data` |
| `parameterTypes` | `errorMessage` |
| `args` | — |
| `group`、`version` | — |

### 3. 请求与响应关联

客户端维护：

```java
Map<String, CompletableFuture<RpcResponse>> responseMap =
        new ConcurrentHashMap<>();
```

一次调用的主要流程：

1. 生成唯一的本进程请求 ID，并创建 `CompletableFuture<RpcResponse>`。
2. **先**将 `requestId -> future` 存入 `responseMap`，**再**通过 Channel 发送请求。
3. 调用线程使用 `future.get(timeout, TimeUnit.MILLISECONDS)` 等待结果。
4. 收到响应后，通过响应中的 `requestId` 找到并完成对应 Future。
5. 请求完成或等待超时后，清理对应映射。

该设计支持一个连接上存在多个在途 RPC 请求，并通过请求 ID 关联响应；业务方法目前仍同步等待调用结果。

### 4. 服务端业务线程池

`RequestHandler` 将收到的业务请求提交给专用线程池，避免在 Netty I/O 线程中直接执行目标业务方法。当前线程池配置为：

| 参数 | 当前值 |
| --- | --- |
| 核心线程数 | `8` |
| 最大线程数 | `16` |
| 空闲线程存活时间 | `60s` |
| 等待队列 | `LinkedBlockingQueue<>(1000)` |

随后根据 `group + version + serviceName` 找到服务实例，并通过反射调用对应的方法。

### 5. 服务发现、缓存与连接复用

- 服务提供者将服务接口对应的服务键与 `IP:port` 注册到 Nacos。
- 消费者查询健康实例，基于简单轮询选择实例，并将结果缓存，默认有效期 **30 秒**。
- 同一地址的 Netty Channel 存在客户端缓存中，可在后续 RPC 请求中复用。

**当前设计边界：** 这属于基于缓存与轮询的初步实例选择方案，不等同于已经实现完善的故障自动摘除、请求级负载均衡或失败重试机制。

## 待完善事项

项目目前已覆盖 RPC 的主要基础链路，后续可以逐步完善：

- [ ] 将服务端注册地址改为可配置，兼容有线网卡、容器、云服务器等环境。
- [ ] 完善连接断开检测、连接失效清理和重连机制。
- [ ] 完善 RPC 失败响应到客户端异常的传播，而不仅仅提取 `data` 字段。
- [ ] 补充 Netty 写入失败处理、请求超时清理与异常场景的自动化测试。
- [ ] 统一请求与响应两侧的消息大小限制，并增加输入校验与资源保护。
- [ ] 完善基于实例健康状态的故障切换与更细粒度的负载均衡。
- [ ] 完善优雅停机、线程池资源释放及服务下线流程。
- [ ] 增加单元测试、集成测试与可复现的吞吐量/延迟基准测试。
- [ ] 按需要补充可观测性、鉴权、限流、链路追踪等服务治理能力。

## 仓库地址

**GitHub：** [JesseLooy/KettyRpc](https://github.com/JesseLooy/KettyRpc)

欢迎通过 Issue 交流 RPC 底层实现与工程改进建议。
