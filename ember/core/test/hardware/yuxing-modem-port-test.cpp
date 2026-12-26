#include <gtest/gtest.h>
#include <array>
#include "bootstrap/machines/yuxing/yuxing-modem-port.hpp"
#include "logic/hardware/mouse-yuxing/mouse-yuxing.hpp"
#include "logic/hardware/scheduler/master-scheduler.hpp"

namespace {
namespace hw = ember::contracts::hardware;
constexpr hw::MasterTime ticks = 15;
struct Input : hw::BusDevice {
  hw::BusRead read(std::uint16_t) override { return hw::driveBus(0, 0); }
  void write(std::uint16_t, std::uint8_t) override {}
};
struct Mouse : hw::InputPortDevice {
  ember::logic::hardware::MouseYuxing device;
  int reads = 0;
  hw::BusRead read(std::uint16_t) override {
    ++reads;
    return hw::driveBus(device.read(), 1);
  }
  void write(std::uint16_t, std::uint8_t value) override { device.write(value); }
};
struct Irq : hw::IrqOutput {
  bool active = false;
  void set(bool level) override { active = level; }
};
struct Port {
  Input input;
  Mouse mouse;
  Irq irq;
  ember::logic::hardware::MasterScheduler clock;
  ember::bootstrap::YuxingModemPort bus{input, mouse, clock, irq, ticks};
  void write(std::uint8_t value) { bus.write(0x4016, value); }
  void wait(int cycles) { clock.advance(cycles * ticks); }
  int readByte() {
    int value = 0;
    for (int i = 0; i < 8; ++i) value |= ((bus.read(0x4017).value >> 1) & 1) << i;
    return value;
  }
};
TEST(YuxingModemPort, BothMouseClocksCarryFullPackets) {
  for (bool enabled : {false, true}) for (int cycles : {6, 16}) for (auto address : {0x4016, 0x4017}) {
    Port p;
    p.bus.enable(enabled);
    auto& m = p.mouse.device;
    m.reset();
    m.setPacketMotion(true);
    m.move(7, -2, m.BUTTON_LEFT);
    m.syncFrame();
    for (int byte : {0x63, 0x3e, 0x07}) {
      for (int bit = 0; bit < 9; ++bit) {
        p.write(0);
        p.wait(cycles);
        p.write(1);
        p.wait(180);
        const int expected = bit == 0 ? 0 : bit == 8 ? 1 : (byte >> (7 - bit)) & 1;
        EXPECT_EQ((p.bus.read(address).value & 1) ^ 1, expected);
      }
    }
    EXPECT_EQ(p.mouse.reads, 27);
    EXPECT_EQ(p.bus.takeSent(), -1);
  }
}
TEST(YuxingModemPort, StopBitFollowedByReceiveEnableStaysSerial) {
  for (int cycles : {6, 16}) {
    Port p;
    p.bus.enable(true);
    for (int value = 0; value < 256; ++value) {
      p.write(2);
      for (int i = 0; i < 8; ++i) p.write((value & (1 << i)) ? 0 : 2);
      p.write(0);
      ASSERT_EQ(p.bus.takeSent(), value);
      p.wait(cycles);
      p.write(1);
      ASSERT_TRUE(p.bus.receive(value));
      p.wait(550);
      ASSERT_TRUE(p.irq.active);
      ASSERT_EQ(p.readByte(), value);
      ASSERT_FALSE(p.irq.active);
    }
    EXPECT_EQ(p.mouse.reads, 0);
  }
}
TEST(YuxingModemPort, CallNoticeAndFirstByte) {
  Port p;
  p.bus.enable(true);
  const std::uint8_t payload = 0xa5;
  ASSERT_TRUE(p.bus.receiveCall(&payload, 1));
  for (int expected : {0x60, 0x08}) {
    p.write(1);
    p.bus.read(0x4017);
    p.write(0);
    p.bus.read(0x4017);
    p.bus.read(0x4017);
    EXPECT_EQ(p.readByte(), expected);
    EXPECT_EQ(p.bus.read(0x4017).value & 2, 2);
  }
  p.write(1);
  p.wait(550);
  ASSERT_TRUE(p.irq.active);
  EXPECT_EQ(p.readByte(), payload);
  EXPECT_EQ(p.mouse.reads, 0);
}
}  // namespace
