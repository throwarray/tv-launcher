package dev.throwarray.tvlauncher;

interface IShellService {
    // Reserved by Shizuku: called when the user service is torn down.
    void destroy() = 16777114;

    // Runs `sh -c command` as the Shizuku (shell/root) user and returns combined output.
    String exec(String command) = 1;
}
