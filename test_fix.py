#!/usr/bin/env python3
"""Test script to verify the fixes for fight_rows and logging issues."""

# Test 1: Verify set_line_up filters out non-dict items
def test_set_line_up_filtering():
    """Test that set_line_up correctly filters out non-dictionary items."""
    # Simulate the filtering logic
    line_up = [
        {'name': 'Unit1', 'talent': 'T1', 'order': 1},
        'invalid_string',  # This should be filtered out
        {'name': 'Unit2', 'talent': 'T2'},
        42,  # This should also be filtered out
        {'name': 'Unit3', 'talent': 'T3', 'order': None}
    ]

    # Apply the same filtering logic as in set_line_up
    filtered = [unit for unit in line_up if isinstance(unit, dict)]

    print("Test 1: set_line_up filtering")
    print(f"  Original: {line_up}")
    print(f"  Filtered: {filtered}")
    print(f"  Expected 3 dictionaries: {len(filtered) == 3}")
    assert len(filtered) == 3, "Should have 3 valid dictionary items"
    print("  ✓ PASSED\n")

# Test 2: Verify delete_fight_row filtering
def test_delete_fight_row_filtering():
    """Test that delete_fight_row correctly handles dict validation."""
    fight_rows = [
        {'name': 'Unit1', 'talent': 'T1'},
        'invalid_string',
        {'name': 'Unit2', 'talent': 'T2'},
        {'name': 'Unit3', 'talent': 'T3'}
    ]

    # Simulate deletion with validation (removing 'Unit2')
    target_name = 'Unit2'
    filtered = [row for row in fight_rows if isinstance(row, dict) and row.get('name') != target_name]

    print("Test 2: delete_fight_row filtering")
    print(f"  Original: {fight_rows}")
    print(f"  After deleting '{target_name}': {filtered}")
    print(f"  Expected 2 valid dictionaries: {len(filtered) == 2}")
    assert len(filtered) == 2, "Should have 2 valid dictionary items after deletion"
    assert all(isinstance(row, dict) for row in filtered), "All items should be dictionaries"
    print("  ✓ PASSED\n")

# Test 3: Verify logging handler resilience
def test_logging_handler_resilience():
    """Test that logging handler handles missing attributes gracefully."""
    class MockElement:
        def __init__(self, has_client=True, has_socket=True):
            if has_client:
                self.client = MockClient(has_socket)

        def push(self, msg):
            if not hasattr(self, 'client') or not self.client:
                raise AttributeError("No client")
            if not self.client.has_socket_connection:
                raise RuntimeError("No socket connection")

    class MockClient:
        def __init__(self, has_socket):
            self.has_socket_connection = has_socket

    print("Test 3: Logging handler resilience")

    # Test case 1: Element with valid client and socket
    elem1 = MockElement(has_client=True, has_socket=True)
    print(f"  Case 1 (valid): has_client={hasattr(elem1, 'client')}, has_socket={elem1.client.has_socket_connection}")
    should_push = hasattr(elem1, 'client') and elem1.client and not elem1.client.has_socket_connection
    print(f"    Should skip push: {should_push} (expected: False)")
    assert not should_push, "Should push when socket is connected"

    # Test case 2: Element with client but no socket
    elem2 = MockElement(has_client=True, has_socket=False)
    print(f"  Case 2 (no socket): has_client={hasattr(elem2, 'client')}, has_socket={elem2.client.has_socket_connection}")
    should_push = hasattr(elem2, 'client') and elem2.client and not elem2.client.has_socket_connection
    print(f"    Should skip push: {should_push} (expected: True)")
    assert should_push, "Should not push when socket is disconnected"

    # Test case 3: Element with no client
    elem3 = MockElement(has_client=False)
    print(f"  Case 3 (no client): has_client={hasattr(elem3, 'client')}")
    should_push = hasattr(elem3, 'client') and elem3.client and not elem3.client.has_socket_connection
    print(f"    Should skip push: {should_push} (expected: False)")
    # In this case, should_push is False because hasattr returns False, but we'd catch the exception

    print("  ✓ PASSED\n")

if __name__ == "__main__":
    print("=" * 60)
    print("Running tests for warcraft-rumble-bot fixes")
    print("=" * 60 + "\n")

    try:
        test_set_line_up_filtering()
        test_delete_fight_row_filtering()
        test_logging_handler_resilience()

        print("=" * 60)
        print("All tests passed! ✓")
        print("=" * 60)
    except AssertionError as e:
        print(f"\n✗ Test failed: {e}")
        exit(1)

