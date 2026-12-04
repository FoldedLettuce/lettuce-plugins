package com.velocitypowered.api.proxy;
public interface ProxyServer { int getPlayerCount(); com.velocitypowered.api.scheduler.Scheduler getScheduler(); void shutdown(); com.velocitypowered.api.command.CommandManager getCommandManager(); com.velocitypowered.api.command.ConsoleCommandSource getConsoleCommandSource(); }
