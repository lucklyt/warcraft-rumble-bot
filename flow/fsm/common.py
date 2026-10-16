# cython: language_level=3
"""
Common utilities and helpers for FSM states.
"""
from conf.conf import log
from flow.game_processor import processor


def restart_game():
    """
    Restart the game by closing and reopening it.
    Updates the last_battle_time to prevent immediate timeout.
    """
    import time
    from flow.context import ctx
    
    log.warning("重启游戏...")
    processor.close_game()
    processor.open_game()
    ctx.last_battle_time = time.time()
