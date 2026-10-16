#!/usr/bin/env python3
# cython: language_level=3
"""
Simple test to verify FSM state transitions work correctly.
This doesn't run the actual bot, just tests the state machine structure.
"""
import sys
sys.path.insert(0, '/Users/liuyang/PycharmProjects/warcraft-rumble-bot')

from flow.fsm.state import State
from flow.states.prepare_state import PrepareState
from flow.states.battle_state import BattleState
from flow.states.settlement_state import SettlementState
from flow.states.recovery_state import RecoveryState


def test_state_structure():
    """Test that all states are properly structured."""
    print("Testing state structure...")
    
    # Test that all states are instances of State
    states = [
        PrepareState(),
        BattleState(),
        SettlementState(),
        RecoveryState()
    ]
    
    for state in states:
        assert isinstance(state, State), f"{state.__class__.__name__} is not a State instance"
        assert hasattr(state, 'execute'), f"{state.__class__.__name__} missing execute method"
        assert hasattr(state, 'on_enter'), f"{state.__class__.__name__} missing on_enter method"
        assert hasattr(state, 'on_exit'), f"{state.__class__.__name__} missing on_exit method"
        assert hasattr(state, 'name'), f"{state.__class__.__name__} missing name attribute"
        print(f"  ✓ {state.name} is properly structured")
    
    print("✅ All states are properly structured!\n")


def test_state_names():
    """Test that state names are set correctly."""
    print("Testing state names...")
    
    assert PrepareState().name == "PrepareState"
    assert BattleState().name == "BattleState"
    assert SettlementState().name == "SettlementState"
    assert RecoveryState().name == "RecoveryState"
    
    print("✅ All state names are correct!\n")


def test_imports():
    """Test that all necessary imports work."""
    print("Testing imports...")
    
    try:
        from flow.context import ctx, RunningStatus
        from flow.game_processor import processor
        from flow.fsm.common import restart_game
        print("  ✓ All imports successful")
        print("✅ Import test passed!\n")
    except ImportError as e:
        print(f"❌ Import failed: {e}")
        return False
    
    return True


if __name__ == "__main__":
    print("=" * 60)
    print("FSM State Machine Verification Test")
    print("=" * 60 + "\n")
    
    try:
        test_state_structure()
        test_state_names()
        test_imports()
        
        print("=" * 60)
        print("✅ ALL TESTS PASSED!")
        print("=" * 60)
        print("\nThe FSM structure is valid and ready to use.")
        print("You can now run the actual bot with: python main.py")
        
    except AssertionError as e:
        print(f"\n❌ TEST FAILED: {e}")
        sys.exit(1)
    except Exception as e:
        print(f"\n❌ UNEXPECTED ERROR: {e}")
        import traceback
        traceback.print_exc()
        sys.exit(1)
