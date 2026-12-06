package com.memi.android.shizuku;

/**
 * 在 Shizuku 的 UserService 进程里以 shell/root 身份执行固定命令。
 *
 * 注意：这不是普通 Android Service，不会有 Context/ContentResolver；
 * 只做「执行一条命令并把输出带回去」，不要在这里碰应用数据。
 *
 * destroy 的事务码由 Shizuku 服务端约定（16777114），收到后必须退出进程，
 * 否则 unbind/升级后会留下一个孤儿进程。
 */
interface IMemiShell {
    void destroy() = 16777114;

    String exec(String command) = 1;
}
