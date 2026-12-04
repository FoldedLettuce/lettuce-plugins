package com.velocitypowered.api.command;
public interface CommandManager { boolean hasCommand(String alias); java.util.concurrent.CompletableFuture<Boolean> executeAsync(CommandSource source, String cmdLine); }
