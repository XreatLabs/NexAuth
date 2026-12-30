package probe;

import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

public final class PaperProbe extends JavaPlugin {
  private Runnable cleanup;

  @Override
  public void onEnable() {
    cleanup = ConsumerProbe.attach(getServer().getPluginManager().getPlugin("NexAuth"),
        Player.class, World.class);
  }

  @Override
  public void onDisable() {
    if (cleanup != null) cleanup.run();
  }
}
