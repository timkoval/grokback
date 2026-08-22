{ pkgs, ... }:
{
  android = {
    enable = true;
  };

  languages.java.enable = true;
  languages.rust.enable = true;

  enterShell = ''
    echo "Grokback: ANDROID_HOME=$ANDROID_HOME"
    echo "pair: grok agent serve --bind 0.0.0.0:2419 --secret \"\$GROK_AGENT_SECRET\""
  '';
}
