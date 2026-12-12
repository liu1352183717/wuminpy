package com.wumin.terminal;

/**
 * 终端字节接收端：任何「能接收原始字节写进 shell」的东西都实现它。
 *
 * 存在的理由：TCP 桥（{@link TerminalTcpBridge}）要能把远端键盘的字节
 * 灌进终端会话，但它住在基础层 :runtime-shared，不能反向依赖
 * feature 层的 :merminal（那会破坏分层）。
 *
 * 所以这里只留最小契约（一个 write），由 :merminal 的 TerminalSession 实现。
 * 依赖方向变成：:merminal → :runtime-shared（本来就是），桥接器只认识接口。
 */
public interface TerminalByteSink {

    /**
     * 写入原始字节。
     *
     * @param data   字节缓冲
     * @param offset 起始偏移
     * @param count  长度
     */
    void write(byte[] data, int offset, int count);
}
